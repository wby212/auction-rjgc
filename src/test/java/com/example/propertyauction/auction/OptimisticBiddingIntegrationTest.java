package com.example.propertyauction.auction;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.propertyauction.support.AuctionIntegrationSupport;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * 并发方案 B（乐观并发：条件更新 + 重试）必须与方案 A 给出同样的业务结果。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "auction.closing.enabled=false", "auction.anti-sniping.enabled=false",
        "auction.bidding.concurrency=optimistic"
})
class OptimisticBiddingIntegrationTest extends AuctionIntegrationSupport {
    private static final int BIDDERS = 16;
    private final List<String> bidderNames = new ArrayList<>();
    private PostedListing listing;

    @AfterEach
    void removeBidders() {
        if (listing != null) {
            jdbc.update("DELETE FROM bid WHERE auction_id = ?", listing.auctionId());
            jdbc.update("UPDATE auction SET current_price = NULL, leader_id = NULL WHERE id = ?", listing.auctionId());
        }
        for (String name : bidderNames) {
            jdbc.update("DELETE FROM app_user WHERE username = ?", name);
        }
    }

    @Test
    void exactlyOneOfManyEqualConcurrentBidsWinsEachRound() throws Exception {
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        listing = submit(seller, listingForm());
        approve(reviewer, listing);
        var now = databaseNow();
        setWindow(listing, now.minusMinutes(1), now.plusMinutes(10));
        var bidders = createBidders();

        var firstRound = race(bidders, 1_000_000);
        assertThat(firstRound.stream().filter(status -> status == 201).count()).isEqualTo(1);
        assertThat(firstRound).allMatch(status -> status == 201 || status == 409);

        var secondRound = race(bidders, 1_010_000);
        assertThat(secondRound.stream().filter(status -> status == 201).count()).isEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM bid WHERE auction_id = ?", Long.class,
                listing.auctionId())).isEqualTo(2);
        var row = jdbc.queryForMap("""
                SELECT a.current_price AS price, a.leader_id AS leader, b.amount AS lastAmount, b.bidder_id AS lastBidder
                FROM auction a JOIN bid b ON b.auction_id = a.id
                WHERE a.id = ? ORDER BY b.id DESC LIMIT 1
                """, listing.auctionId());
        assertThat(((Number) row.get("price")).longValue()).isEqualTo(1_010_000);
        assertThat(((Number) row.get("lastAmount")).longValue()).isEqualTo(1_010_000);
        assertThat(((Number) row.get("leader")).longValue()).isEqualTo(((Number) row.get("lastBidder")).longValue());
    }

    private List<Actor> createBidders() throws Exception {
        String hash = new BCryptPasswordEncoder().encode(DEMO_PASSWORD);
        List<Actor> actors = new ArrayList<>();
        for (int i = 0; i < BIDDERS; i++) {
            String name = "optimistic_" + UUID.randomUUID();
            jdbc.update("INSERT INTO app_user (username, password_hash, role) VALUES (?, ?, 'BIDDER')", name, hash);
            bidderNames.add(name);
            actors.add(signIn(name));
        }
        return actors;
    }

    private List<Integer> race(List<Actor> bidders, long amount) throws Exception {
        var start = new CyclicBarrier(bidders.size());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> results = new ArrayList<>();
            for (var bidder : bidders) {
                results.add(executor.submit(() -> {
                    start.await(10, SECONDS);
                    return bid(listing, bidder, amount).status();
                }));
            }
            List<Integer> statuses = new ArrayList<>();
            for (var result : results) {
                statuses.add(result.get(20, SECONDS));
            }
            return statuses;
        }
    }
}
