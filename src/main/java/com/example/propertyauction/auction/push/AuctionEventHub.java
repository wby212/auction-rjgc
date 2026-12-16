package com.example.propertyauction.auction.push;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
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
 *   <li><b>只在事务提交后推送</b>：客户端收到事件后立即重新查询，必须能读到已提交的新数据；回滚的出价不会被推送。</li>
 *   <li>推送在单独的单线程里进行：不占用出价请求的线程和数据库连接，且同一场次的事件按发生顺序送达。</li>
 *   <li>定时发送注释行作为心跳，及时清理已断开的连接，也防止中间代理因空闲断开。</li>
 * </ul>
 * 这是单机实现；多实例部署时需要借助 Redis Pub/Sub 等把事件广播到每个实例，本项目为单体部署，不涉及。
 */
@Component
public class AuctionEventHub implements DisposableBean {
    private static final Logger logger = LoggerFactory.getLogger(AuctionEventHub.class);

    private final Map<Long, Set<SseEmitter>> subscribers = new ConcurrentHashMap<>();
    private final ExecutorService sender = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "auction-push");
        thread.setDaemon(true);
        return thread;
    });
    private final long timeoutMillis;

    public AuctionEventHub(@Value("${auction.push.timeout-ms:1800000}") long timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
    }

    /** 登记一个订阅者，并立即发送 ready 事件（告诉客户端连接已建立，同时让响应头尽快到达客户端）。 */
    public SseEmitter subscribe(long auctionId, String serverTime) {
        SseEmitter emitter = new SseEmitter(timeoutMillis);
        subscribers.compute(auctionId, (id, set) -> {
            Set<SseEmitter> target = set == null ? ConcurrentHashMap.newKeySet() : set;
            target.add(emitter);
            return target;
        });
        emitter.onCompletion(() -> remove(auctionId, emitter));
        emitter.onTimeout(() -> {
            remove(auctionId, emitter);
            emitter.complete(); // 超时后客户端（EventSource）会按 retry 间隔自动重连
        });
        emitter.onError(error -> remove(auctionId, emitter));
        try {
            emitter.send(SseEmitter.event().name("ready").reconnectTime(3000)
                    .data(Map.of("auctionId", auctionId, "serverTime", serverTime), MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException exception) {
            remove(auctionId, emitter);
        }
        return emitter;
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
            for (SseEmitter emitter : targets) {
                try {
                    emitter.send(SseEmitter.event().name(event.type()).data(event, MediaType.APPLICATION_JSON));
                } catch (IOException | IllegalStateException exception) {
                    drop(event.auctionId(), emitter);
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
            for (SseEmitter emitter : targets) {
                try {
                    emitter.send(SseEmitter.event().comment("ping"));
                } catch (IOException | IllegalStateException exception) {
                    drop(auctionId, emitter);
                }
            }
        }));
    }

    public int subscriberCount(long auctionId) {
        var targets = subscribers.get(auctionId);
        return targets == null ? 0 : targets.size();
    }

    private void drop(long auctionId, SseEmitter emitter) {
        remove(auctionId, emitter);
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
            // 连接已经不可用，忽略
        }
    }

    private void remove(long auctionId, SseEmitter emitter) {
        subscribers.computeIfPresent(auctionId, (id, set) -> {
            set.remove(emitter);
            return set.isEmpty() ? null : set;
        });
    }

    /** 应用关闭时主动结束所有长连接，避免拖慢停机。 */
    @Override
    public void destroy() throws InterruptedException {
        subscribers.values().forEach(targets -> targets.forEach(emitter -> {
            try {
                emitter.complete();
            } catch (RuntimeException ignored) {
                // 忽略
            }
        }));
        subscribers.clear();
        sender.shutdown();
        if (!sender.awaitTermination(2, TimeUnit.SECONDS)) {
            logger.warn("Auction push thread did not stop in time");
        }
    }
}
