package com.example.propertyauction.auction;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.propertyauction.auction.persistence.AuctionMapper;
import com.example.propertyauction.auction.service.AuctionClosingService;
import com.example.propertyauction.auction.service.BidService;
import com.example.propertyauction.support.AuctionIntegrationSupport;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "auction.closing.enabled=false", "auction.anti-sniping.enabled=false"
})
@Import(BiddingIntegrationTest.ProbeConfiguration.class)
class BiddingIntegrationTest extends AuctionIntegrationSupport {
    @Autowired
    private DataSource dataSource;

    @Autowired
    private BidService bidService;

    @Autowired
    private AuctionClosingService closingService;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private StatementProbe probe;

    @Test
    void checksRolesInputVisibilityAndStartTimeBeforeAcceptingABid() throws Exception {
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        var buyer = signIn("buyer_a");
        var form = listingForm();
        var listing = submit(seller, form);
        String path = auctionPath(listing) + "/bids";

        assertError(rawRequest("POST", path, "{", null), 401, "UNAUTHENTICATED");
        assertError(rawRequest("POST", path, "{", seller), 403, "FORBIDDEN");
        for (String body : List.of("{}", "{\"amount\":0}", "{\"amount\":-1}", "{\"amount\":1000000.0}",
                "{\"amount\":\"1000000\"}", "{\"amount\":9223372036854775808}")) {
            assertInvalidField(rawRequest("POST", path, body, buyer), "amount");
        }
        assertInvalidField(request("POST", AUCTIONS + "/-1/bids", Map.of("amount", 1_000_000), buyer), "auctionId");
        assertError(bid(listing, buyer, 1_000_000), 404, "AUCTION_NOT_FOUND");
        assertThat(review(reviewer, listing, Map.of("decision", "REJECT", "reason", "需补充资料")).status())
                .isEqualTo(200);
        assertError(bid(listing, buyer, 1_000_000), 404, "AUCTION_NOT_FOUND");
        assertThat(request("PUT", SELLER_LISTINGS + "/" + listing.listingId(), form, seller).status())
                .isEqualTo(200);
        approve(reviewer, listing);
        assertError(bid(listing, buyer, 1_000_000), 409, "NOT_STARTED");
        assertThat(closingService.closeIfDue(listing.auctionId())).isFalse();
        assertThat(request("GET", path, null, buyer).body().isEmpty()).isTrue();
    }

    @Test
    void enforcesTheMinimumStepAndLeadingBidderRules() throws Exception {
        var listing = openListing();
        var first = signIn("buyer_a");
        var second = signIn("buyer_b");

        var belowStart = bid(listing, first, 990_000);
        assertError(belowStart, 409, "PRICE_TOO_LOW");
        assertThat(belowStart.body().path("currentPrice").isNull()).isTrue();
        assertThat(belowStart.body().path("minNextPrice").asLong()).isEqualTo(1_000_000);
        assertError(bid(listing, first, 1_005_000), 409, "INVALID_STEP");
        var accepted = bid(listing, first, 1_000_000);
        assertThat(accepted.status()).isEqualTo(201);
        assertThat(accepted.body().path("auctionId").asLong()).isEqualTo(listing.auctionId());
        assertThat(accepted.body().path("leader").path("displayName").asString()).isEqualTo("buyer_a");

        var retried = bid(listing, first, 1_000_000);
        assertThat(retried.status()).isEqualTo(201);
        assertThat(retried.body()).isEqualTo(accepted.body());
        assertError(bid(listing, first, 1_010_000), 409, "ALREADY_LEADING");
        var tooLow = bid(listing, second, 1_005_000);
        assertError(tooLow, 409, "PRICE_TOO_LOW");
        var wrongStep = bid(listing, second, 1_015_000);
        assertError(wrongStep, 409, "INVALID_STEP");
        for (var conflict : List.of(tooLow, wrongStep)) {
            assertThat(conflict.body().path("currentPrice").asLong()).isEqualTo(1_000_000);
            assertThat(conflict.body().path("minNextPrice").asLong()).isEqualTo(1_010_000);
        }
        assertThat(bid(listing, second, 1_030_000).status()).isEqualTo(201);
        assertThat(bid(listing, first, 1_000_000).body()).isEqualTo(accepted.body());
        var history = assertCommittedMarket(listing, first, 1_030_000, second.userId(), 2);
        assertThat(history.get(0).path("acceptedAt")).isEqualTo(accepted.body().path("acceptedAt"));
        assertThat(history.get(0).path("bidId")).isEqualTo(accepted.body().path("bidId"));
        setWindow(listing, databaseNow().minusMinutes(1), databaseNow());
        assertThat(closingService.closeIfDue(listing.auctionId())).isTrue();
        var settledRetry = bid(listing, first, 1_000_000);
        assertThat(settledRetry.status()).isEqualTo(201);
        assertThat(settledRetry.body()).isEqualTo(accepted.body());
    }

    @Test
    void rejectsARaiseOfMoreThanTenSteps() throws Exception {
        var listing = openListing();          // 开一场正在拍的拍卖：起拍价 100 万，步长 1 万
        var first = signIn("buyer_a");        // 竞买人 A 登录
        var second = signIn("buyer_b");       // 竞买人 B 登录

        // ① A 首笔报 110 万：超过上限，应被拒绝，并告诉前端上限是 109 万
        var tooHigh = bid(listing, first, 1_100_000);
        assertError(tooHigh, 409, "PRICE_TOO_HIGH");
        assertThat(tooHigh.body().path("maxNextPrice").asLong()).isEqualTo(1_090_000);

        // ② A 报 109 万：刚好等于上限，应成功（201 表示成功）
        assertThat(bid(listing, first, 1_090_000).status()).isEqualTo(201);

        // ③ B 报 120 万：超过上限，应被拒绝
        var tooHighAgain = bid(listing, second, 1_200_000);
        assertError(tooHighAgain, 409, "PRICE_TOO_HIGH");
        assertThat(tooHighAgain.body().path("maxNextPrice").asLong()).isEqualTo(1_190_000);

        // ④ B 报 119 万：成功
        assertThat(bid(listing, second, 1_190_000).status()).isEqualTo(201);

        // ⑤ 去数据库核对：当前价是多少、领先者是 B、只记录了 2 笔出价（被拒绝的两笔没有写进去）
        assertCommittedMarket(listing, first, 1_190_000, second.userId(), 2);
    }

        


    @Test
    void commitsExactlyOneEqualBidFromTwoSessions() throws Exception {
        var listing = openListing();
        var first = signIn("buyer_a");
        var second = signIn("buyer_b");

        var outcomes = raceBids(listing, first, 1_000_000, second, 1_000_000);
        assertThat(outcomes.stream().map(Response::status).toList()).containsExactlyInAnyOrder(201, 409);
        var accepted = outcomes.stream().filter(result -> result.status() == 201).findFirst().orElseThrow().body();
        var refused = outcomes.stream().filter(result -> result.status() == 409).findFirst().orElseThrow();
        assertError(refused, 409, "PRICE_TOO_LOW");
        assertThat(refused.body().path("currentPrice").asLong()).isEqualTo(1_000_000);
        assertThat(refused.body().path("minNextPrice").asLong()).isEqualTo(1_010_000);

        long winner = accepted.path("leader").path("userId").asLong();
        assertThat(winner).isEqualTo(outcomes.getFirst().status() == 201 ? first.userId() : second.userId());
        var history = assertCommittedMarket(listing, first, 1_000_000, winner, 1);
        assertThat(history.get(0).path("bidId")).isEqualTo(accepted.path("bidId"));
    }

    @Test
    void keepsTheHigherBidRegardlessOfLockAcquisitionOrder() throws Exception {
        var listing = openListing();
        var first = signIn("buyer_a");
        var second = signIn("buyer_b");

        var outcomes = raceBids(listing, first, 1_010_000, second, 1_020_000);
        assertThat(outcomes.get(1).status()).isEqualTo(201);
        boolean lowerAccepted = outcomes.getFirst().status() == 201;
        if (!lowerAccepted) {
            assertError(outcomes.getFirst(), 409, "PRICE_TOO_LOW");
            assertThat(outcomes.getFirst().body().path("currentPrice").asLong()).isEqualTo(1_020_000);
        }
        var history = assertCommittedMarket(listing, first, 1_020_000, second.userId(), lowerAccepted ? 2 : 1);
        if (lowerAccepted) {
            assertThat(history.get(0).path("amount").asLong()).isEqualTo(1_010_000);
        }
        assertThat(history.get(history.size() - 1).path("bidId")).isEqualTo(outcomes.get(1).body().path("bidId"));
    }

    @Test
    void doesNotWrapTheMinimumPriceWhenTheNextStepExceedsBigint() throws Exception {
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        var first = signIn("buyer_a");
        var second = signIn("buyer_b");
        var form = listingForm();
        form.put("startPrice", Long.MAX_VALUE - 1);
        form.put("step", 2);
        var listing = submit(seller, form);
        approve(reviewer, listing);
        var now = databaseNow();
        setWindow(listing, now.minusMinutes(1), now.plusMinutes(5));

        assertThat(bid(listing, first, Long.MAX_VALUE - 1).status()).isEqualTo(201);
        var refused = bid(listing, second, Long.MAX_VALUE);
        assertError(refused, 409, "PRICE_TOO_LOW");
        assertThat(refused.body().path("minNextPrice").toString()).isEqualTo("9223372036854775808");
        var detail = request("GET", auctionPath(listing), null, second).body();
        assertThat(detail.path("minNextPrice")).isEqualTo(refused.body().path("minNextPrice"));
    }

    @Test
    void rejectsABidThatWaitsForTheRowLockPastTheDeadline() throws Exception {
        var listing = openListing();
        var buyer = signIn("buyer_a");
        var endAt = databaseNow().plusSeconds(4);
        setWindow(listing, endAt.minusMinutes(1), endAt);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor();
             var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            Future<Response> waitingBid;
            try {
                try (var lock = connection.prepareStatement("SELECT id FROM auction WHERE id = ? FOR UPDATE")) {
                    lock.setLong(1, listing.auctionId());
                    try (var rows = lock.executeQuery()) {
                        assertThat(rows.next()).isTrue();
                    }
                }
                var attemptingLock = probe.watchNextLock(listing.auctionId());
                waitingBid = executor.submit(() -> bid(listing, buyer, 1_000_000));
                await(attemptingLock);
                assertThat(databaseNow()).isBefore(endAt);
                assertThat(waitingBid.isDone()).isFalse();
                awaitDatabaseTime(endAt);
            } finally {
                connection.rollback();
            }
            assertError(waitingBid.get(10, SECONDS), 409, "ENDED");
        }

        assertThat(closingService.closeIfDue(listing.auctionId())).isTrue();
        assertThat(closingService.closeIfDue(listing.auctionId())).isFalse();
        var result = request("GET", auctionPath(listing), null, buyer).body().path("result");
        assertThat(result.path("outcome").asString()).isEqualTo("UNSOLD");
        assertThat(result.path("winner").isNull()).isTrue();
        assertThat(request("GET", auctionPath(listing) + "/bids", null, buyer).body().isEmpty()).isTrue();
    }

    @Test
    void closingWaitsForAnAcceptedBidToCommitBeforeRecordingTheWinner() throws Exception {
        var listing = openListing();
        var buyer = signIn("buyer_a");
        var endAt = databaseNow().plusSeconds(4);
        setWindow(listing, endAt.minusMinutes(1), endAt);
        var bidWritten = new CountDownLatch(1);
        var releaseCommit = new CountDownLatch(1);
        BidService.AcceptedBid accepted;

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var writing = executor.submit(() -> transactions.execute(status -> {
                var receipt = bidService.placeBid(listing.auctionId(), buyer.userId(), 1_000_000);
                bidWritten.countDown();
                await(releaseCommit, 12);
                return receipt;
            }));
            Future<Boolean> closing;
            try {
                await(bidWritten);
                awaitDatabaseTime(endAt);
                var attemptingLock = probe.watchNextLock(listing.auctionId());
                closing = executor.submit(() -> closingService.closeIfDue(listing.auctionId()));
                await(attemptingLock);
                assertThat(closing.isDone()).isFalse();
            } finally {
                releaseCommit.countDown();
            }
            accepted = writing.get(10, SECONDS);
            assertThat(closing.get(10, SECONDS)).isTrue();
        }

        assertThat(accepted.acceptedAt()).isBefore(endAt);
        assertThat(closingService.closeIfDue(listing.auctionId())).isFalse();
        var history = assertCommittedMarket(listing, buyer, 1_000_000, buyer.userId(), 1);
        assertThat(history.get(0).path("bidId").asLong()).isEqualTo(accepted.bidId());
        var result = request("GET", auctionPath(listing), null, buyer).body().path("result");
        assertThat(result.path("outcome").asString()).isEqualTo("SOLD");
        assertThat(result.path("winner").path("userId").asLong()).isEqualTo(buyer.userId());
        assertThat(result.path("finalPrice").asLong()).isEqualTo(accepted.amount());
    }

    @Test
    void rollsBackTheBidInsertWhenUpdatingTheLeaderFails() throws Exception {
        var listing = openListing();
        var buyer = signIn("buyer_a");
        probe.failingUpdate.set(listing.auctionId());
        try {
            assertError(bid(listing, buyer, 1_000_000), 500, "INTERNAL_ERROR");
        } finally {
            probe.failingUpdate.set(0);
        }

        assertThat(request("GET", auctionPath(listing) + "/bids", null, buyer).body().isEmpty()).isTrue();
        var row = jdbc.queryForMap("SELECT current_price, leader_id FROM auction WHERE id = ?", listing.auctionId());
        assertThat(row.get("current_price")).isNull();
        assertThat(row.get("leader_id")).isNull();
        assertThat(bid(listing, buyer, 1_000_000).status()).isEqualTo(201);
        assertCommittedMarket(listing, buyer, 1_000_000, buyer.userId(), 1);
    }

    private PostedListing openListing() throws Exception {
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        var listing = submit(seller, listingForm());
        approve(reviewer, listing);
        var now = databaseNow();
        setWindow(listing, now.minusMinutes(1), now.plusMinutes(5));
        return listing;
    }

    private List<Response> raceBids(PostedListing listing, Actor first, long firstPrice, Actor second, long secondPrice)
            throws Exception {
        var start = new CyclicBarrier(2);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var firstBid = executor.submit(() -> {
                start.await(5, SECONDS);
                return bid(listing, first, firstPrice);
            });
            var secondBid = executor.submit(() -> {
                start.await(5, SECONDS);
                return bid(listing, second, secondPrice);
            });
            return List.of(firstBid.get(12, SECONDS), secondBid.get(12, SECONDS));
        }
    }

    private JsonNode assertCommittedMarket(PostedListing listing, Actor viewer, long price, long leader, int count)
            throws Exception {
        var detail = request("GET", auctionPath(listing), null, viewer);
        var history = request("GET", auctionPath(listing) + "/bids", null, viewer);
        assertThat(detail.status()).isEqualTo(200);
        assertThat(history.status()).isEqualTo(200);
        assertThat(detail.body().path("currentPrice").asLong()).isEqualTo(price);
        assertThat(detail.body().path("leader").path("userId").asLong()).isEqualTo(leader);
        assertThat(history.body().size()).isEqualTo(count);
        assertThat(ids(history.body(), "bidId")).isSorted();
        var last = history.body().get(count - 1);
        assertThat(last.path("amount").asLong()).isEqualTo(price);
        assertThat(last.path("bidder").path("userId").asLong()).isEqualTo(leader);
        assertThat(OffsetDateTime.parse(last.path("acceptedAt").asString()).getOffset().toString()).isEqualTo("+08:00");
        var row = jdbc.queryForMap("SELECT current_price, leader_id FROM auction WHERE id = ?", listing.auctionId());
        assertThat(((Number) row.get("current_price")).longValue()).isEqualTo(price);
        assertThat(((Number) row.get("leader_id")).longValue()).isEqualTo(leader);
        return history.body();
    }

    private void awaitDatabaseTime(LocalDateTime target) throws InterruptedException {
        long timeout = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (databaseNow().isBefore(target)) {
            if (System.nanoTime() >= timeout) {
                throw new AssertionError("Database time did not reach " + target);
            }
            Thread.sleep(25);
        }
    }

    private static void await(CountDownLatch latch) {
        await(latch, 5);
    }

    private static void await(CountDownLatch latch, long seconds) {
        try {
            assertThat(latch.await(seconds, SECONDS)).as("expected the concurrent database operation to start").isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfiguration {
        @Bean
        StatementProbe statementProbe() {
            return new StatementProbe();
        }
    }

    @Intercepts({
            @Signature(type = Executor.class, method = "query",
                    args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
            @Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class})
    })
    static class StatementProbe implements Interceptor {
        private final AtomicReference<WatchedLock> watched = new AtomicReference<>();
        private final AtomicLong failingUpdate = new AtomicLong();

        CountDownLatch watchNextLock(long auctionId) {
            var latch = new CountDownLatch(1);
            watched.set(new WatchedLock(auctionId, latch));
            return latch;
        }

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            var statement = (MappedStatement) invocation.getArgs()[0];
            if (invocation.getArgs()[1] instanceof Map<?, ?> parameters
                    && parameters.containsKey("auctionId")
                    && parameters.get("auctionId") instanceof Number auctionId) {
                if (statement.getId().equals(AuctionMapper.class.getName() + ".lockById")) {
                    var watch = watched.get();
                    if (watch != null && watch.auctionId() == auctionId.longValue()
                            && watched.compareAndSet(watch, null)) {
                        watch.started().countDown();
                    }
                }
                if (statement.getId().equals(AuctionMapper.class.getName() + ".updateLeader")
                        && failingUpdate.get() == auctionId.longValue()) {
                    throw new DataIntegrityViolationException("Test failure after inserting the bid");
                }
            }
            return invocation.proceed();
        }

        private record WatchedLock(long auctionId, CountDownLatch started) {
        }
    }
}
