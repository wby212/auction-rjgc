package com.example.propertyauction.auction;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.propertyauction.auction.service.AuctionClosingService;
import com.example.propertyauction.auction.service.BidService;
import com.example.propertyauction.support.AuctionIntegrationSupport;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 延时竞价（防狙击）：截止前 120 秒内的有效出价把截止时间顺延为"出价时间 + 120 秒"。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "auction.closing.enabled=false",
        "auction.anti-sniping.enabled=true", "auction.anti-sniping.window-seconds=120",
        "auction.anti-sniping.extension-seconds=120", "auction.anti-sniping.max-total-extension-seconds=600"
})
class AntiSnipingIntegrationTest extends AuctionIntegrationSupport {
    private static final Duration EXTENSION = Duration.ofSeconds(120);

    @Autowired
    private BidService bidService;

    @Autowired
    private AuctionClosingService closingService;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void aBidInsideTheFinalWindowExtendsTheDeadlineEveryTime() throws Exception {
        var listing = openListing(Duration.ofSeconds(30));
        var originalEnd = endAt(listing);
        var buyerA = signIn("buyer_a");
        var buyerB = signIn("buyer_b");

        var first = bid(listing, buyerA, 1_000_000);
        assertThat(first.status()).isEqualTo(201);
        assertThat(first.body().path("extended").asBoolean()).isTrue();
        var firstAccepted = time(first.body().path("acceptedAt").asString());
        var firstEnd = time(first.body().path("endAt").asString());
        assertThat(firstEnd).isEqualTo(firstAccepted.plus(EXTENSION)).isAfter(originalEnd);
        assertThat(endAt(listing)).isEqualTo(firstEnd);
        var detail = request("GET", auctionPath(listing), null, buyerB).body();
        assertThat(time(detail.path("endAt").asString())).isEqualTo(firstEnd);
        assertThat(detail.path("phase").asString()).isEqualTo("OPEN");

        // 再次在窗口内出价，截止时间继续顺延（可多次触发）。
        var second = bid(listing, buyerB, 1_010_000);
        var replay = bid(listing, buyerA, 1_000_000);
        assertThat(replay.status()).isEqualTo(201);
        assertThat(replay.body()).isEqualTo(first.body());
        assertThat(request("GET", auctionPath(listing) + "/bids", null, buyerA).body().size()).isEqualTo(2);
        assertThat(second.status()).isEqualTo(201);
        assertThat(second.body().path("extended").asBoolean()).isTrue();
        var secondEnd = time(second.body().path("endAt").asString());
        assertThat(secondEnd).isEqualTo(time(second.body().path("acceptedAt").asString()).plus(EXTENSION))
                .isAfter(firstEnd);
        assertThat(endAt(listing)).isEqualTo(secondEnd);
    }

    @Test
    void aBidBeforeTheFinalWindowKeepsTheDeadline() throws Exception {
        var listing = openListing(Duration.ofMinutes(10));
        var originalEnd = endAt(listing);
        var buyer = signIn("buyer_a");

        var receipt = bid(listing, buyer, 1_000_000);
        assertThat(receipt.status()).isEqualTo(201);
        assertThat(receipt.body().path("extended").asBoolean()).isFalse();
        assertThat(time(receipt.body().path("endAt").asString())).isEqualTo(originalEnd);
        assertThat(endAt(listing)).isEqualTo(originalEnd);
    }

    @Test
    void theTotalExtensionIsCappedRelativeToTheOriginalDeadline() throws Exception {
        // FR-27：累计顺延不超过上限（本测试为 600 秒）。模拟该场已被顺延过多次：原定截止在 550 秒前。
        var listing = openListing(Duration.ofSeconds(30));
        var now = databaseNow();
        var original = now.minusSeconds(550);
        jdbc.update("UPDATE auction SET original_end_at = ? WHERE id = ?", original, listing.auctionId());
        var buyer = signIn("buyer_a");

        var receipt = bid(listing, buyer, 1_000_000);
        assertThat(receipt.status()).isEqualTo(201);
        assertThat(receipt.body().path("extended").asBoolean()).isTrue();
        var cap = original.plusSeconds(600);
        assertThat(time(receipt.body().path("endAt").asString())).isEqualTo(cap);
        assertThat(endAt(listing)).isEqualTo(cap);
        assertThat(jdbc.queryForObject("SELECT original_end_at FROM auction WHERE id = ?", LocalDateTime.class,
                listing.auctionId())).isEqualTo(original);
    }

    @Test
    void noFurtherExtensionOnceTheCapIsReached() throws Exception {
        var listing = openListing(Duration.ofSeconds(30));
        var originalEnd = endAt(listing);
        jdbc.update("UPDATE auction SET original_end_at = ? WHERE id = ?", originalEnd.minusSeconds(600),
                listing.auctionId());
        var buyer = signIn("buyer_a");

        var receipt = bid(listing, buyer, 1_000_000);
        assertThat(receipt.status()).isEqualTo(201);
        assertThat(receipt.body().path("extended").asBoolean()).isFalse();
        assertThat(endAt(listing)).isEqualTo(originalEnd);
    }

    @Test
    void theFirstExtensionRemembersTheOriginalDeadline() throws Exception {
        var listing = openListing(Duration.ofSeconds(30));
        var originalEnd = endAt(listing);
        var buyerA = signIn("buyer_a");
        var buyerB = signIn("buyer_b");

        assertThat(bid(listing, buyerA, 1_000_000).status()).isEqualTo(201);
        assertThat(bid(listing, buyerB, 1_010_000).status()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT original_end_at FROM auction WHERE id = ?", LocalDateTime.class,
                listing.auctionId())).isEqualTo(originalEnd);
    }

    @Test
    void rejectedBidsNeverExtendTheDeadline() throws Exception {
        var listing = openListing(Duration.ofSeconds(30));
        var originalEnd = endAt(listing);
        var buyer = signIn("buyer_a");

        assertError(bid(listing, buyer, 999_000), 409, "PRICE_TOO_LOW");
        assertError(bid(listing, buyer, 1_005_000), 409, "INVALID_STEP");
        assertThat(endAt(listing)).isEqualTo(originalEnd);
    }

    @Test
    void closingThatRacesALastSecondBidSeesTheExtendedDeadline() throws Exception {
        // 出价事务在截止前持有行锁；落槌任务在原截止时间之后到达，只能等待。出价提交并顺延后，落槌任务重新读取
        // end_at，发现尚未到期，因此不结算。这正是"加锁后再读时间"带来的保证。
        var listing = openListing(Duration.ofSeconds(3));
        var originalEnd = endAt(listing);
        var buyer = signIn("buyer_a");
        var bidWritten = new CountDownLatch(1);
        var releaseCommit = new CountDownLatch(1);
        BidService.AcceptedBid accepted;

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var writing = executor.submit(() -> transactions.execute(status -> {
                var receipt = bidService.placeBid(listing.auctionId(), buyer.userId(), 1_000_000);
                bidWritten.countDown();
                await(releaseCommit, 15);
                return receipt;
            }));
            Future<Boolean> closing;
            try {
                await(bidWritten, 5);
                awaitDatabaseTime(originalEnd);
                closing = executor.submit(() -> closingService.closeIfDue(listing.auctionId()));
                Thread.sleep(500);
                assertThat(closing.isDone()).as("closing must wait for the bid's row lock").isFalse();
            } finally {
                releaseCommit.countDown();
            }
            accepted = writing.get(10, SECONDS);
            assertThat(closing.get(10, SECONDS)).as("closing must not settle an extended auction").isFalse();
        }

        assertThat(accepted.acceptedAt()).isBefore(originalEnd);
        assertThat(accepted.extended()).isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM auction WHERE id = ?", String.class, listing.auctionId()))
                .isEqualTo("APPROVED");
        assertThat(endAt(listing)).isEqualTo(accepted.acceptedAt().plus(EXTENSION));

        // 顺延后的截止时间到达后，照常落槌成交。
        var now = databaseNow();
        setWindow(listing, now.minusMinutes(2), now.minusSeconds(1));
        assertThat(closingService.closeIfDue(listing.auctionId())).isTrue();
        var result = request("GET", auctionPath(listing), null, buyer).body().path("result");
        assertThat(result.path("outcome").asString()).isEqualTo("SOLD");
        assertThat(result.path("finalPrice").asLong()).isEqualTo(1_000_000);
    }

    private PostedListing openListing(Duration remaining) throws Exception {
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        var listing = submit(seller, listingForm());
        approve(reviewer, listing);
        var now = databaseNow();
        setWindow(listing, now.minusMinutes(1), now.plus(remaining));
        return listing;
    }

    private LocalDateTime endAt(PostedListing listing) {
        return jdbc.queryForObject("SELECT end_at FROM auction WHERE id = ?", LocalDateTime.class, listing.auctionId());
    }

    private static LocalDateTime time(String value) {
        return OffsetDateTime.parse(value).toLocalDateTime();
    }

    private void awaitDatabaseTime(LocalDateTime target) throws InterruptedException {
        long timeout = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!databaseNow().isAfter(target)) {
            if (System.nanoTime() >= timeout) {
                throw new AssertionError("Database time did not pass " + target);
            }
            Thread.sleep(25);
        }
    }

    private static void await(CountDownLatch latch, long seconds) {
        try {
            assertThat(latch.await(seconds, SECONDS)).as("expected the concurrent operation to start").isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }
}
