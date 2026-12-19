package com.example.propertyauction.auction;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.propertyauction.auction.push.AuctionEventHub;
import com.example.propertyauction.auction.service.AuctionClosingService;
import com.example.propertyauction.auction.service.BidService;
import com.example.propertyauction.support.AuctionIntegrationSupport;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FR-30 / NFR-03：出价、落槌、撤销发布在事务提交后推送给正在查看该场次的客户端，延迟小于 1 秒。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "auction.closing.enabled=false", "auction.anti-sniping.enabled=false",
        "auction.push.heartbeat-ms=200"
})
class RealtimePushIntegrationTest extends AuctionIntegrationSupport {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    private int port;

    @Autowired
    private AuctionEventHub hub;

    @Autowired
    private AuctionClosingService closingService;

    @Autowired
    private BidService bidService;

    @Autowired
    private TransactionTemplate transactions;

    private final HttpClient streamClient = HttpClient.newHttpClient();

    @AfterEach
    void closeStreams() {
        streamClient.shutdownNow();
    }

    @Test
    void anAcceptedBidReachesOtherViewersWithinOneSecond() throws Exception {
        var listing = openListing();
        var buyerA = signIn("buyer_a");
        var viewer = subscribe(listing, signIn("buyer_b"));

        long sent = System.nanoTime();
        assertThat(bid(listing, buyerA, 1_000_000).status()).isEqualTo(201);
        var event = viewer.next("bid", 1000);
        long latencyMillis = (System.nanoTime() - sent) / 1_000_000;

        assertThat(event.path("auctionId").asLong()).isEqualTo(listing.auctionId());
        assertThat(event.path("currentPrice").asLong()).isEqualTo(1_000_000);
        assertThat(event.path("leader").path("userId").asLong()).isEqualTo(buyerA.userId());
        assertThat(event.path("leader").path("displayName").asString()).isEqualTo("buyer_a");
        assertThat(event.path("endAt").asString()).isNotBlank();
        assertThat(latencyMillis).as("NFR-03 push latency").isLessThan(1000);
    }

    @Test
    void everyViewerOfTheAuctionReceivesTheSameEventsInOrder() throws Exception {
        var listing = openListing();
        var buyerA = signIn("buyer_a");
        var buyerB = signIn("buyer_b");
        var first = subscribe(listing, buyerA);
        var second = subscribe(listing, signIn("seller_demo"));
        assertThat(hub.subscriberCount(listing.auctionId())).isEqualTo(2);

        assertThat(bid(listing, buyerA, 1_000_000).status()).isEqualTo(201);
        assertThat(bid(listing, buyerB, 1_010_000).status()).isEqualTo(201);

        for (var viewer : java.util.List.of(first, second)) {
            assertThat(viewer.next("bid", 1000).path("currentPrice").asLong()).isEqualTo(1_000_000);
            assertThat(viewer.next("bid", 1000).path("currentPrice").asLong()).isEqualTo(1_010_000);
        }
    }

    @Test
    void rejectedAndRolledBackBidsAreNeverPushed() throws Exception {
        var listing = openListing();
        var buyer = signIn("buyer_a");
        var viewer = subscribe(listing, signIn("buyer_b"));

        assertError(bid(listing, buyer, 999_000), 409, "PRICE_TOO_LOW");
        assertError(bid(listing, buyer, 1_005_000), 409, "INVALID_STEP");
        // 出价本身成功，但外层事务回滚：数据没有提交，就不能推送。
        transactions.executeWithoutResult(status -> {
            bidService.placeBid(listing.auctionId(), buyer.userId(), 1_000_000);
            status.setRollbackOnly();
        });

        viewer.expectSilence(600);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM bid WHERE auction_id = ?", Integer.class,
                listing.auctionId())).isZero();
    }

    /**
     * 幂等重试（同一人重发已受理的同一报价）返回原回执，但行情没有变化，不能再推送一次：
     * 否则其他人会收到一条"当前价 = 旧价格、领先者 = 旧出价人"的过期事件，落槌之后重试还会推送出"竞价中"的事件。
     */
    @Test
    void anIdempotentRetryReturnsTheOriginalReceiptWithoutPushingAgain() throws Exception {
        var listing = openListing();
        var buyerA = signIn("buyer_a");
        var buyerB = signIn("buyer_b");
        var viewer = subscribe(listing, signIn("seller_demo"));

        var original = bid(listing, buyerA, 1_000_000);
        assertThat(original.status()).isEqualTo(201);
        assertThat(viewer.next("bid", 1000).path("currentPrice").asLong()).isEqualTo(1_000_000);
        assertThat(bid(listing, buyerB, 1_010_000).status()).isEqualTo(201);
        assertThat(viewer.next("bid", 1000).path("currentPrice").asLong()).isEqualTo(1_010_000);

        var retried = bid(listing, buyerA, 1_000_000);
        assertThat(retried.status()).isEqualTo(201);
        assertThat(retried.body()).isEqualTo(original.body());
        viewer.expectSilence(600);

        var now = databaseNow();
        setWindow(listing, now.minusMinutes(2), now.minusSeconds(1));
        assertThat(closingService.closeIfDue(listing.auctionId())).isTrue();
        assertThat(viewer.next("closed", 1000).path("status").asString()).isEqualTo("SOLD");
        assertThat(bid(listing, buyerA, 1_000_000).body()).isEqualTo(original.body());
        viewer.expectSilence(600);
    }

    @Test
    void closingPushesTheOutcome() throws Exception {
        var listing = openListing();
        var buyer = signIn("buyer_a");
        var viewer = subscribe(listing, signIn("buyer_b"));
        assertThat(bid(listing, buyer, 1_000_000).status()).isEqualTo(201);
        viewer.next("bid", 1000);

        var now = databaseNow();
        setWindow(listing, now.minusMinutes(2), now.minusSeconds(1));
        assertThat(closingService.closeIfDue(listing.auctionId())).isTrue();

        var closed = viewer.next("closed", 1000);
        assertThat(closed.path("status").asString()).isEqualTo("SOLD");
        assertThat(closed.path("currentPrice").asLong()).isEqualTo(1_000_000);
    }

    @Test
    void unpublishingPushesWithdrawn() throws Exception {
        var listing = openListing();
        var viewer = subscribe(listing, signIn("buyer_a"));

        var result = request("POST", REVIEWS + "/" + listing.auctionId() + "/unpublish", null, signIn("reviewer_demo"));
        assertThat(result.status()).as("unpublish: %s", result.body()).isEqualTo(200);

        assertThat(viewer.next("withdrawn", 1000).path("status").asString()).isEqualTo("WITHDRAWN");
    }

    @Test
    void subscribingFollowsTheSameRulesAsTheDetailPage() throws Exception {
        var listing = openListing();
        assertThat(open(listing.auctionId(), null).statusCode()).isEqualTo(401);

        var seller = signIn("seller_demo");
        var pending = submit(seller, listingForm());
        assertThat(open(pending.auctionId(), seller).statusCode()).isEqualTo(404);
        assertThat(hub.subscriberCount(pending.auctionId())).isZero();
    }

    @Test
    void closedConnectionsAreCleanedUpByTheHeartbeat() throws Exception {
        var listing = openListing();
        var viewer = subscribe(listing, signIn("buyer_a"));
        assertThat(hub.subscriberCount(listing.auctionId())).isEqualTo(1);

        viewer.close();

        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (hub.subscriberCount(listing.auctionId()) > 0 && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(hub.subscriberCount(listing.auctionId())).isZero();
    }

    /**
     * 退出登录后，该会话此前建立的推送连接必须立即关闭：否则已退出的人仍能持续收到报价金额和领先者。
     * 同一账号在另一处登录的会话、其他用户的会话不受影响。
     */
    @Test
    void loggingOutClosesThatSessionsStreamsAndLeavesOtherSessionsAlone() throws Exception {
        var listing = openListing();
        var buyerA = signIn("buyer_a");
        var leaving = signIn("buyer_b");
        var sameUserElsewhere = signIn("buyer_b");
        var leavingFirstTab = subscribe(listing, leaving);
        var leavingSecondTab = subscribe(listing, leaving);
        var stayingStream = subscribe(listing, sameUserElsewhere);
        var sellerStream = subscribe(listing, signIn("seller_demo"));
        assertThat(hub.subscriberCount(listing.auctionId())).isEqualTo(4);

        assertThat(request("POST", "/api/logout", null, leaving).status()).isEqualTo(204);
        assertError(request("GET", "/api/session", null, leaving), 401, "UNAUTHENTICATED");
        // 退出登录的响应返回时，该会话的两条连接已经不在推送名单里
        assertThat(hub.subscriberCount(listing.auctionId())).isEqualTo(2);

        assertThat(bid(listing, buyerA, 1_000_000).status()).isEqualTo(201);
        assertThat(stayingStream.next("bid", 1000).path("currentPrice").asLong()).isEqualTo(1_000_000);
        assertThat(sellerStream.next("bid", 1000).path("currentPrice").asLong()).isEqualTo(1_000_000);
        leavingFirstTab.expectClosedWithoutFurtherEvents(2000);
        leavingSecondTab.expectClosedWithoutFurtherEvents(2000);

        // 旧会话不能再订阅；重新登录后可以
        assertThat(open(listing.auctionId(), leaving).statusCode()).isEqualTo(401);
        var back = subscribe(listing, signIn("buyer_b"));
        assertThat(bid(listing, sameUserElsewhere, 1_010_000).status()).isEqualTo(201);
        assertThat(back.next("bid", 1000).path("currentPrice").asLong()).isEqualTo(1_010_000);
    }

    /** 会话超时失效与退出登录同等对待：失效后不再收到后续报价。 */
    @Test
    void anExpiredSessionStopsReceivingEvents() throws Exception {
        var listing = openListing();
        var buyerA = signIn("buyer_a");
        var idle = signIn("buyer_b");
        var idleStream = subscribe(listing, idle);
        var activeStream = subscribe(listing, signIn("seller_demo"));

        // 把这一个会话的空闲超时调成 1 秒并等它过期；容器在下一次检查该会话时将其销毁（与后台定时清理走同一条路径）
        SESSIONS.get(idle.cookie().split("=", 2)[1]).setMaxInactiveInterval(1);
        Thread.sleep(1500);
        assertError(request("GET", "/api/session", null, idle), 401, "UNAUTHENTICATED");
        assertThat(hub.subscriberCount(listing.auctionId())).isEqualTo(1);

        assertThat(bid(listing, buyerA, 1_000_000).status()).isEqualTo(201);
        assertThat(activeStream.next("bid", 1000).path("currentPrice").asLong()).isEqualTo(1_000_000);
        idleStream.expectClosedWithoutFurtherEvents(2000);
    }

    /** 订阅过程中会话已经失效时不登记连接；会话失效时由容器回调关闭连接（不依赖具体的 Servlet 容器）。 */
    @Test
    void connectionsLiveAndDieWithTheirSession() throws Exception {
        var listing = openListing();

        var ended = new MockHttpSession();
        ended.invalidate();
        assertThat(hub.subscribe(listing.auctionId(), ended, "now")).isEmpty();
        assertThat(hub.subscriberCount(listing.auctionId())).isZero();

        var session = new MockHttpSession();
        assertThat(hub.subscribe(listing.auctionId(), session, "now")).isPresent();
        assertThat(hub.subscribe(listing.auctionId(), session, "now")).isPresent();
        var other = new MockHttpSession();
        assertThat(hub.subscribe(listing.auctionId(), other, "now")).isPresent();
        assertThat(hub.subscriberCount(listing.auctionId())).isEqualTo(3);

        session.invalidate();
        assertThat(hub.subscriberCount(listing.auctionId())).isEqualTo(1);
        other.invalidate();
        assertThat(hub.subscriberCount(listing.auctionId())).isZero();
    }

    /** 记录容器创建的会话，仅供上面的超时测试调短某个会话的有效期。 */
    private static final Map<String, HttpSession> SESSIONS = new ConcurrentHashMap<>();

    @TestConfiguration
    static class SessionTracking {
        @Bean
        HttpSessionListener sessionTracker() {
            return new HttpSessionListener() {
                @Override
                public void sessionCreated(HttpSessionEvent event) {
                    SESSIONS.put(event.getSession().getId(), event.getSession());
                }

                @Override
                public void sessionDestroyed(HttpSessionEvent event) {
                    SESSIONS.remove(event.getSession().getId());
                }
            };
        }
    }

    private PostedListing openListing() throws Exception {
        var listing = submit(signIn("seller_demo"), listingForm());
        approve(signIn("reviewer_demo"), listing);
        var now = databaseNow();
        setWindow(listing, now.minusMinutes(1), now.plusMinutes(30));
        return listing;
    }

    private HttpResponse<Stream<String>> open(long auctionId, Actor actor) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + AUCTIONS + "/" + auctionId + "/events"))
                .header("Accept", "text/event-stream");
        if (actor != null) {
            request.header("Cookie", actor.cookie());
        }
        return streamClient.sendAsync(request.GET().build(), HttpResponse.BodyHandlers.ofLines()).get(5, SECONDS);
    }

    /** 打开 SSE 连接，在后台线程里逐行解析事件，并等待 ready 事件确认已登记。 */
    private Probe subscribe(PostedListing listing, Actor actor) throws Exception {
        var response = open(listing.auctionId(), actor);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
        var probe = new Probe(response.body());
        var ready = probe.next("ready", 2000);
        assertThat(ready.path("auctionId").asLong()).isEqualTo(listing.auctionId());
        assertThat(ready.path("serverTime").asString()).isNotBlank();
        return probe;
    }

    private record Event(String name, JsonNode data) {
    }

    private static final class Probe {
        private final BlockingQueue<Event> events = new LinkedBlockingQueue<>();
        private final Stream<String> lines;
        private final CompletableFuture<Void> finished;

        Probe(Stream<String> lines) {
            this.lines = lines;
            this.finished = CompletableFuture.runAsync(this::read);
        }

        private void read() {
            String[] name = {"message"};
            StringBuilder data = new StringBuilder();
            try {
                lines.forEach(line -> {
                    if (line.isEmpty()) {
                        if (!data.isEmpty()) {
                            events.add(new Event(name[0], JSON.readTree(data.toString())));
                        }
                        name[0] = "message";
                        data.setLength(0);
                    } else if (line.startsWith("event:")) {
                        name[0] = line.substring(6).trim();
                    } else if (line.startsWith("data:")) {
                        data.append(line.substring(5).trim());
                    }
                });
            } catch (RuntimeException closed) {
                // 连接被关闭
            }
        }

        JsonNode next(String expectedName, long timeoutMillis) throws InterruptedException {
            var event = events.poll(timeoutMillis, MILLISECONDS);
            assertThat(event).as("expected a '%s' event within %d ms", expectedName, timeoutMillis).isNotNull();
            assertThat(event.name()).isEqualTo(expectedName);
            return event.data();
        }

        void expectSilence(long millis) throws InterruptedException {
            assertThat(events.poll(millis, MILLISECONDS)).as("no event expected").isNull();
        }

        /** 服务端在限定时间内主动结束了这条连接，并且结束前没有再发来任何事件。 */
        void expectClosedWithoutFurtherEvents(long millis) throws Exception {
            try {
                finished.get(millis, MILLISECONDS);
            } catch (TimeoutException stillOpen) {
                throw new AssertionError("stream still open after " + millis + " ms; events received meanwhile: " + events);
            }
            assertThat(events).as("events received after the session ended").isEmpty();
        }

        void close() {
            lines.close();
        }
    }
}
