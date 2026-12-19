package com.example.propertyauction.auction.push;

import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionBindingEvent;
import jakarta.servlet.http.HttpSessionBindingListener;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 场次实时推送（FR-30 / NFR-03），基于 Server-Sent Events。
 * <ul>
 *   <li>按场次登记订阅者：每个打开竞价页的客户端持有一条 SSE 长连接。</li>
 *   <li><b>连接挂在登录会话名下</b>：登录状态只在建立连接时校验一次，而连接会保持很久，
 *       所以会话失效（退出登录、超时）时必须主动关闭它名下的全部连接，否则已退出的人仍能收到报价。</li>
 *   <li><b>只在事务提交后推送</b>：客户端收到事件后立即重新查询，必须能读到已提交的新数据；回滚的出价不会被推送。</li>
 *   <li>推送在单独的单线程里进行：不占用出价请求的线程和数据库连接，且同一场次的事件按发生顺序送达。</li>
 *   <li>定时发送注释行作为心跳，及时清理已断开的连接，也防止中间代理因空闲断开。</li>
 * </ul>
 * 这是单机实现；多实例部署时需要借助 Redis Pub/Sub 等把事件广播到每个实例，本项目为单体部署，不涉及。
 */
@Component
public class AuctionEventHub implements DisposableBean {
    private static final Logger logger = LoggerFactory.getLogger(AuctionEventHub.class);

    private static final String SESSION_ATTRIBUTE = AuctionEventHub.class.getName() + ".session";

    /** 一条推送连接：看的是哪个场次，属于哪个登录会话。 */
    private record Connection(long auctionId, String sessionKey, SseEmitter emitter) {
    }

    /** 场次 → 正在看这一场的连接（推送时遍历）。 */
    private final Map<Long, Set<Connection>> subscribers = new ConcurrentHashMap<>();
    /** 登录会话 → 该会话名下的连接。键在会话第一次订阅时建立、会话失效时删除；键不存在表示会话已失效，不再接受登记。 */
    private final Map<String, Set<Connection>> sessions = new ConcurrentHashMap<>();
    /** 登记连接、移除连接、结束会话都要同时改上面两张表，用同一把锁，避免出现“会话已经结束、连接却刚登记进来”。 */
    private final Object registry = new Object();
    /** 同一会话同时发起多个订阅（多个标签页）时，保证只建立一个会话标记。 */
    private final Object bindingLock = new Object();
    private final ExecutorService sender = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "auction-push");
        thread.setDaemon(true);
        return thread;
    });
    private final long timeoutMillis;

    public AuctionEventHub(@Value("${auction.push.timeout-ms:1800000}") long timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
    }

    /**
     * 登记一个订阅者，并立即发送 ready 事件（告诉客户端连接已建立，同时让响应头尽快到达客户端）。
     * 连接挂在发起订阅的登录会话名下，会话失效时随之关闭。
     *
     * @param session 发起订阅的登录会话（调用方已校验过登录状态）
     * @return 会话在登记过程中已经失效时返回 empty，调用方应按未登录处理
     */
    public Optional<SseEmitter> subscribe(long auctionId, HttpSession session, String serverTime) {
        String sessionKey = bind(session);
        if (sessionKey == null) {
            return Optional.empty();
        }
        SseEmitter emitter = new SseEmitter(timeoutMillis);
        Connection connection = new Connection(auctionId, sessionKey, emitter);
        synchronized (registry) {
            Set<Connection> owned = sessions.get(sessionKey);
            if (owned == null) {
                return Optional.empty(); // 会话刚刚失效
            }
            owned.add(connection);
            subscribers.computeIfAbsent(auctionId, id -> ConcurrentHashMap.newKeySet()).add(connection);
        }
        if (!isAlive(session)) {
            // 极少见：会话恰好在绑定标记的同时失效，容器没有回调到这个标记，这里自己收尾
            closeSession(sessionKey);
            return Optional.empty();
        }
        emitter.onCompletion(() -> remove(connection));
        emitter.onTimeout(() -> {
            remove(connection);
            emitter.complete(); // 超时后客户端（EventSource）会按 retry 间隔自动重连
        });
        emitter.onError(error -> remove(connection));
        try {
            emitter.send(SseEmitter.event().name("ready").reconnectTime(3000)
                    .data(Map.of("auctionId", auctionId, "serverTime", serverTime), MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException exception) {
            remove(connection);
        }
        return Optional.of(emitter);
    }

    /**
     * 取得（首次订阅时建立）这个会话的标记并返回它的键。标记作为会话属性保存：
     * 会话失效时容器会回调标记的 valueUnbound，由此得知“这个会话结束了”。会话已失效时返回 null。
     */
    private String bind(HttpSession session) {
        synchronized (bindingLock) {
            SessionBinding binding = null;
            try {
                if (session.getAttribute(SESSION_ATTRIBUTE) instanceof SessionBinding existing) {
                    return existing.key;
                }
                binding = new SessionBinding();
                sessions.put(binding.key, new HashSet<>());
                session.setAttribute(SESSION_ATTRIBUTE, binding);
                return binding.key;
            } catch (IllegalStateException invalidated) {
                if (binding != null) {
                    sessions.remove(binding.key);
                }
                return null;
            }
        }
    }

    private static boolean isAlive(HttpSession session) {
        try {
            return session.getAttribute(SESSION_ATTRIBUTE) != null;
        } catch (IllegalStateException invalidated) {
            return false;
        }
    }

    /**
     * 存放在登录会话里的标记。会话失效（退出登录调用 invalidate、空闲超时被容器清理）时，
     * 容器逐个解除会话属性并回调 valueUnbound，这里随即关闭该会话名下的全部推送连接。
     * 标记跟着会话对象走，重新登录时更换会话 ID（防会话固定）不影响它。会话保存在本机内存中，标记无需序列化。
     */
    private final class SessionBinding implements HttpSessionBindingListener {
        private final String key = UUID.randomUUID().toString();

        @Override
        public void valueUnbound(HttpSessionBindingEvent event) {
            closeSession(key);
        }
    }

    /** 结束一个登录会话的全部推送连接：先从名单里移除（此后的事件不会再发给它们），再关闭连接。其他会话不受影响。 */
    private void closeSession(String sessionKey) {
        List<Connection> closing;
        synchronized (registry) {
            Set<Connection> owned = sessions.remove(sessionKey);
            if (owned == null) {
                return;
            }
            closing = List.copyOf(owned);
            closing.forEach(this::unlist);
        }
        closing.forEach(connection -> complete(connection.emitter()));
    }

    /** 当前事务提交后再推送；没有事务时立即推送。 */
    public void publishAfterCommit(AuctionEvent event) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publish(event);
                }
            });
        } else {
            publish(event);
        }
    }

    /** 异步推送给该场次的所有订阅者。调用方必须保证数据已经提交。 */
    public void publish(AuctionEvent event) {
        if (!subscribers.containsKey(event.auctionId())) {
            return; // 没人在看这一场，不占用推送线程
        }
        sender.execute(() -> {
            var targets = subscribers.get(event.auctionId());
            if (targets == null) {
                return;
            }
            for (Connection connection : targets) {
                try {
                    connection.emitter()
                            .send(SseEmitter.event().name(event.type()).data(event, MediaType.APPLICATION_JSON));
                } catch (IOException | IllegalStateException exception) {
                    drop(connection);
                }
            }
        });
    }

    @Scheduled(fixedDelayString = "${auction.push.heartbeat-ms:15000}")
    public void heartbeat() {
        if (subscribers.isEmpty()) {
            return;
        }
        sender.execute(() -> subscribers.forEach((auctionId, targets) -> {
            for (Connection connection : targets) {
                try {
                    connection.emitter().send(SseEmitter.event().comment("ping"));
                } catch (IOException | IllegalStateException exception) {
                    drop(connection);
                }
            }
        }));
    }

    public int subscriberCount(long auctionId) {
        var targets = subscribers.get(auctionId);
        return targets == null ? 0 : targets.size();
    }

    private void drop(Connection connection) {
        remove(connection);
        complete(connection.emitter());
    }

    private static void complete(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
            // 连接已经不可用，忽略
        }
    }

    /** 一条连接自己结束（客户端断开、超时、发送失败）：从两张表里都去掉。会话的键保留到会话失效。 */
    private void remove(Connection connection) {
        synchronized (registry) {
            unlist(connection);
            Set<Connection> owned = sessions.get(connection.sessionKey());
            if (owned != null) {
                owned.remove(connection);
            }
        }
    }

    /** 从场次的推送名单里去掉一条连接。调用方必须持有 registry 锁。 */
    private void unlist(Connection connection) {
        subscribers.computeIfPresent(connection.auctionId(), (id, set) -> {
            set.remove(connection);
            return set.isEmpty() ? null : set;
        });
    }

    /**
     * 应用开始关闭时立即结束所有长连接。必须赶在 Web 服务器“优雅停机”之前：
     * 优雅停机会等待进行中的请求结束，而推送连接不会自己结束，不处理的话每次停机都要等满超时（默认 30 秒）。
     * ContextClosedEvent 在停机流程的最开始发布，早于优雅停机。
     */
    @EventListener(ContextClosedEvent.class)
    public void closeAllConnections() {
        List<Connection> open;
        synchronized (registry) {
            open = subscribers.values().stream().flatMap(Set::stream).toList();
            subscribers.clear();
            sessions.clear();
        }
        open.forEach(connection -> complete(connection.emitter()));
    }

    @Override
    public void destroy() throws InterruptedException {
        closeAllConnections();
        sender.shutdown();
        if (!sender.awaitTermination(2, TimeUnit.SECONDS)) {
            logger.warn("Auction push thread did not stop in time");
        }
    }
}
