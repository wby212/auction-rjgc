package com.example.propertyauction.auction;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.propertyauction.auction.service.AuctionClosingService;
import com.example.propertyauction.support.AuctionIntegrationSupport;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "auction.closing.enabled=false", "auction.anti-sniping.enabled=false"
})
class AuctionReadIntegrationTest extends AuctionIntegrationSupport {
    @Autowired
    private AuctionClosingService closingService;

    @Test
    void sessionReturnsTheLoggedInUserAndLogoutInvalidatesTheCookie() throws Exception {
        assertError(request("GET", "/api/session", null, null), 401, "UNAUTHENTICATED");
        var buyer = signIn("buyer_a");
        var session = request("GET", "/api/session", null, buyer);
        assertThat(session.status()).isEqualTo(200);
        assertThat(session.body().path("userId").asLong()).isEqualTo(buyer.userId());
        assertThat(session.body().path("username").asString()).isEqualTo("buyer_a");
        assertThat(session.body().path("role").asString()).isEqualTo("BIDDER");
        assertThat(request("POST", "/api/logout", null, buyer).status()).isEqualTo(204);
        assertError(request("GET", "/api/session", null, buyer), 401, "UNAUTHENTICATED");
        assertError(request("GET", AUCTIONS, null, buyer), 401, "UNAUTHENTICATED");
    }

    @Test
    void onlyPublishesApprovedAuctionsAndUsesTheSamePhaseForEveryView() throws Exception {
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        var buyer = signIn("buyer_a");
        var listing = submit(seller, listingForm());
        String path = auctionPath(listing);

        assertError(request("GET", AUCTIONS, null, null), 401, "UNAUTHENTICATED");
        assertError(request("GET", path, null, buyer), 404, "AUCTION_NOT_FOUND");
        assertError(request("GET", path + "/bids", null, buyer), 404, "AUCTION_NOT_FOUND");
        assertThat(ids(request("GET", AUCTIONS, null, buyer).body(), "auctionId")).doesNotContain(listing.auctionId());

        assertThat(review(reviewer, listing, Map.of("decision", "REJECT", "reason", "请补充单元号")).status())
                .isEqualTo(200);
        assertError(request("GET", path, null, buyer), 404, "AUCTION_NOT_FOUND");
        assertThat(request("PUT", SELLER_LISTINGS + "/" + listing.listingId(), listingForm(), seller).status())
                .isEqualTo(200);
        assertError(request("GET", path, null, buyer), 404, "AUCTION_NOT_FOUND");
        approve(reviewer, listing);

        var upcoming = request("GET", path, null, buyer);
        assertThat(upcoming.status()).isEqualTo(200);
        assertThat(upcoming.body().path("sellerName").asString()).isEqualTo("seller_demo");
        assertThat(upcoming.body().path("listingId").asLong()).isEqualTo(listing.listingId());
        assertThat(upcoming.body().path("phase").asString()).isEqualTo("UPCOMING");
        assertThat(upcoming.body().path("minNextPrice").isNull()).isTrue();
        for (var reader : List.of(seller, reviewer)) {
            var catalog = request("GET", AUCTIONS, null, reader);
            assertThat(catalog.status()).isEqualTo(200);
            assertThat(findRow(catalog.body(), "auctionId", listing.auctionId()).path("step").asLong())
                    .isEqualTo(10_000);
            assertThat(ids(catalog.body(), "auctionId")).contains(listing.auctionId());
            var detail = request("GET", path, null, reader);
            assertThat(detail.status()).isEqualTo(200);
            assertThat(detail.body().path("listingId")).isEqualTo(upcoming.body().path("listingId"));
            assertThat(detail.body().path("phase")).isEqualTo(upcoming.body().path("phase"));
            assertThat(request("GET", path + "/bids", null, reader).status()).isEqualTo(200);
            assertError(bid(listing, reader, 1_000_000), 403, "FORBIDDEN");
        }

        LocalDateTime now = databaseNow();
        setWindow(listing, now.minusMinutes(1), now.plusMinutes(2));
        var open = request("GET", path, null, buyer).body();
        assertThat(open.path("phase").asString()).isEqualTo("OPEN");
        assertThat(open.path("startPrice").asLong()).isEqualTo(1_000_000);
        assertThat(open.path("minNextPrice").asLong()).isEqualTo(1_000_000);
        assertThat(open.path("currentPrice").isNull()).isTrue();
        assertThat(open.path("leader").isNull()).isTrue();
        assertThat(open.path("result").isNull()).isTrue();
        for (String field : List.of("startAt", "endAt", "serverTime")) {
            assertThat(OffsetDateTime.parse(open.path(field).asString()).getOffset().toString()).isEqualTo("+08:00");
        }
        var summary = findRow(request("GET", AUCTIONS, null, buyer).body(), "auctionId", listing.auctionId());
        var sellerView = findRow(request("GET", SELLER_LISTINGS, null, seller).body(), "listingId", listing.listingId());
        assertThat(summary.path("phase")).isEqualTo(open.path("phase"));
        assertThat(sellerView.path("phase")).isEqualTo(open.path("phase"));
        var history = request("GET", path + "/bids", null, buyer);
        assertThat(history.status()).isEqualTo(200);
        assertThat(history.body().isArray() && history.body().isEmpty()).isTrue();

        setWindow(listing, now.minusMinutes(2), now.minusMinutes(1));
        var closing = request("GET", path, null, buyer).body();
        assertThat(closing.path("phase").asString()).isEqualTo("CLOSING");
        assertThat(closing.path("minNextPrice").isNull()).isTrue();
        assertThat(closing.path("result").isNull()).isTrue();
        assertInvalidField(request("GET", AUCTIONS + "/not-an-id", null, buyer), "auctionId");
        assertInvalidField(request("GET", AUCTIONS + "/0/bids", null, buyer), "auctionId");
        assertError(request("GET", AUCTIONS + "/" + Long.MAX_VALUE, null, buyer), 404, "AUCTION_NOT_FOUND");
    }

    @Test
    void sortsSummariesByStartThenIdAndShowsBothTerminalResults() throws Exception {
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        var firstBuyer = signIn("buyer_a");
        var secondBuyer = signIn("buyer_b");
        var sold = submit(seller, listingForm());
        var unsold = submit(seller, listingForm());
        var later = submit(seller, listingForm());
        approve(reviewer, sold);
        approve(reviewer, unsold);
        approve(reviewer, later);

        var now = databaseNow();
        var start = now.minusMinutes(5);
        var end = now.minusMinutes(1);
        setWindow(sold, start, end);
        setWindow(unsold, start, end);
        setWindow(later, now.plusMinutes(2), now.plusMinutes(3));

        jdbc.update("INSERT INTO bid (auction_id, bidder_id, amount, accepted_at) VALUES (?, ?, ?, ?)",
                sold.auctionId(), firstBuyer.userId(), 1_000_000L, start.plusSeconds(3));
        jdbc.update("INSERT INTO bid (auction_id, bidder_id, amount, accepted_at) VALUES (?, ?, ?, ?)",
                sold.auctionId(), secondBuyer.userId(), 1_020_000L, start.plusSeconds(4));
        jdbc.update("UPDATE auction SET status = 'SOLD', current_price = ?, leader_id = ? WHERE id = ?",
                1_020_000L, secondBuyer.userId(), sold.auctionId());
        jdbc.update("UPDATE auction SET status = 'UNSOLD' WHERE id = ?", unsold.auctionId());

        var summaries = request("GET", AUCTIONS, null, firstBuyer);
        assertThat(summaries.status()).isEqualTo(200);
        assertThat(ids(summaries.body(), "auctionId"))
                .containsSubsequence(later.auctionId(), unsold.auctionId(), sold.auctionId());

        var detail = request("GET", auctionPath(sold), null, firstBuyer).body();
        assertThat(detail.path("phase").asString()).isEqualTo("SOLD");
        assertThat(detail.path("minNextPrice").isNull()).isTrue();
        var result = detail.path("result");
        assertThat(result.path("outcome").asString()).isEqualTo("SOLD");
        assertThat(result.path("winner").path("userId").asLong()).isEqualTo(secondBuyer.userId());
        assertThat(result.path("winner").path("displayName").asString()).isEqualTo("buyer_b");
        assertThat(result.path("finalPrice").asLong()).isEqualTo(1_020_000);
        assertThat(result.path("winner")).isEqualTo(detail.path("leader"));

        var history = request("GET", auctionPath(sold) + "/bids", null, firstBuyer).body();
        assertThat(history.size()).isEqualTo(2);
        assertThat(ids(history, "bidId")).isSorted();
        assertThat(history.get(0).path("bidder").path("displayName").asString()).isEqualTo("buyer_a");
        assertThat(history.get(1).path("amount").asLong()).isEqualTo(1_020_000);
        assertThat(history.get(1).path("acceptedAt").asString()).endsWith("+08:00");

        var noWinner = request("GET", auctionPath(unsold), null, secondBuyer).body().path("result");
        assertThat(noWinner.path("outcome").asString()).isEqualTo("UNSOLD");
        assertThat(noWinner.path("winner").isNull()).isTrue();
        assertThat(noWinner.path("finalPrice").isNull()).isTrue();

        assertError(request("POST", REVIEWS + "/" + sold.auctionId() + "/unpublish", null, reviewer),
                409, "AUCTION_NOT_PUBLISHED");
    }

    @Test
    void searchesTitleAddressAndLayoutWithoutChangingVisibility() throws Exception {
        var seller = signIn("seller_demo");
        var otherSeller = createTemporarySeller();
        var reviewer = signIn("reviewer_demo");
        var buyer = signIn("buyer_a");

        var form = listingForm();
        form.put("title", "景观露台房");
        form.put("address", "青云苑 6 栋 302 室");
        form.put("community", "  银杏院  ");
        var published = submit(seller, form);
        approve(reviewer, published);

        var twoBedroom = listingForm();
        twoBedroom.put("address", "青云苑 银杏院路 7 栋 102 室");
        twoBedroom.put("community", "翠湖苑");
        twoBedroom.put("layout", "两室一厅");
        twoBedroom.put("area", 110);
        var second = submit(seller, twoBedroom);
        approve(reviewer, second);

        var pending = submit(otherSeller, form);
        var ranked = request("GET", search(AUCTIONS, "青云苑"), null, buyer);
        assertThat(ranked.status()).isEqualTo(200);
        assertThat(ids(ranked.body(), "auctionId")).contains(published.auctionId(), second.auctionId())
                .doesNotContain(pending.auctionId());

        for (var reader : List.of(seller, reviewer, buyer)) {
            var combined = request("GET", search(AUCTIONS, "  青云苑　三室  "), null, reader);
            assertThat(combined.status()).isEqualTo(200);
            assertThat(ids(combined.body(), "auctionId")).contains(published.auctionId())
                    .doesNotContain(second.auctionId(), pending.auctionId());
        }
        assertThat(ids(request("GET", search(AUCTIONS, "露台"), null, reviewer).body(), "auctionId"))
                .contains(published.auctionId()).doesNotContain(second.auctionId());
        assertThat(ids(request("GET", search(AUCTIONS, "%"), null, buyer).body(), "auctionId"))
                .doesNotContain(published.auctionId(), second.auctionId());

        for (String filter : List.of("community=" + encode("银杏院"), "layout=" + encode("三室"),
                "title=" + encode("露台"), "address=" + encode("302 室"), "minArea=89.5&maxArea=89.5")) {
            var filtered = request("GET", AUCTIONS + "?" + filter, null, buyer);
            assertThat(filtered.status()).isEqualTo(200);
            assertThat(ids(filtered.body(), "auctionId")).contains(published.auctionId())
                    .doesNotContain(second.auctionId(), pending.auctionId());
        }
        var combined = request("GET", AUCTIONS + "?community=" + encode("银杏院") + "&minArea=100", null, buyer);
        assertThat(ids(combined.body(), "auctionId")).doesNotContain(published.auctionId(), second.auctionId());
        assertThat(request("GET", auctionPath(published), null, buyer).body().path("community").asString())
                .isEqualTo("银杏院");
        assertInvalidField(request("GET", AUCTIONS + "?minArea=abc", null, buyer), "minArea");
        assertInvalidField(request("GET", AUCTIONS + "?minArea=100&maxArea=80", null, buyer), "maxArea");

        var queue = request("GET", search(REVIEWS + "/pending", "青云苑 三室"), null, reviewer);
        assertThat(queue.status()).isEqualTo(200);
        assertThat(ids(queue.body(), "auctionId")).contains(pending.auctionId()).doesNotContain(published.auctionId());
        var own = request("GET", search(SELLER_LISTINGS, "青云苑 三室"), null, seller);
        assertThat(own.status()).isEqualTo(200);
        assertThat(ids(own.body(), "listingId")).contains(published.listingId())
                .doesNotContain(second.listingId(), pending.listingId());
    }

    @Test
    void reviewerWithdrawsAnOpenAuctionAndPreservesAcceptedBids() throws Exception {
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        var buyer = signIn("buyer_a");
        var secondBuyer = signIn("buyer_b");
        var listing = submit(seller, listingForm());
        String path = auctionPath(listing);
        String unpublish = REVIEWS + "/" + listing.auctionId() + "/unpublish";

        assertError(request("POST", unpublish, null, null), 401, "UNAUTHENTICATED");
        assertError(request("POST", unpublish, null, seller), 403, "FORBIDDEN");
        assertError(request("POST", unpublish, null, buyer), 403, "FORBIDDEN");
        assertError(request("POST", unpublish, null, reviewer), 409, "AUCTION_NOT_PUBLISHED");
        assertError(request("POST", REVIEWS + "/" + Long.MAX_VALUE + "/unpublish", null, reviewer),
                404, "AUCTION_NOT_FOUND");

        approve(reviewer, listing);
        var now = databaseNow();
        setWindow(listing, now.minusMinutes(1), now.plusMinutes(5));
        assertThat(bid(listing, buyer, 1_000_000).status()).isEqualTo(201);

        var revoked = request("POST", unpublish, null, reviewer);
        assertThat(revoked.status()).isEqualTo(200);
        assertThat(revoked.body().path("auctionId").asLong()).isEqualTo(listing.auctionId());
        assertThat(revoked.body().path("status").asString()).isEqualTo("WITHDRAWN");
        assertThat(revoked.body().path("rejectReason").isNull()).isTrue();
        for (var reader : List.of(seller, reviewer, buyer)) {
            assertThat(ids(request("GET", AUCTIONS, null, reader).body(), "auctionId"))
                    .doesNotContain(listing.auctionId());
            assertError(request("GET", path, null, reader), 404, "AUCTION_NOT_FOUND");
            assertError(request("GET", path + "/bids", null, reader), 404, "AUCTION_NOT_FOUND");
        }
        assertError(bid(listing, secondBuyer, 1_010_000), 404, "AUCTION_NOT_FOUND");
        assertError(request("POST", unpublish, null, reviewer), 409, "AUCTION_NOT_PUBLISHED");

        var mine = findRow(request("GET", SELLER_LISTINGS, null, seller).body(), "listingId", listing.listingId());
        assertThat(mine.path("phase").asString()).isEqualTo("WITHDRAWN");
        assertThat(mine.path("currentPrice").asLong()).isEqualTo(1_000_000);
        assertThat(mine.path("result").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM bid WHERE auction_id = ?", Long.class,
                listing.auctionId())).isEqualTo(1);
        setWindow(listing, now.minusMinutes(2), now.minusSeconds(1));
        assertThat(closingService.closeIfDue(listing.auctionId())).isFalse();
        assertThat(jdbc.queryForObject("SELECT status FROM auction WHERE id = ?", String.class, listing.auctionId()))
                .isEqualTo("WITHDRAWN");
    }

    @Test
    void reviewerCannotWithdrawAfterDeadlineBeforeSettlement() throws Exception {
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        var buyer = signIn("buyer_a");
        var listing = submit(seller, listingForm());
        approve(reviewer, listing);
        var start = databaseNow().minusMinutes(1);
        setWindow(listing, start, databaseNow().plusMinutes(5));
        assertThat(bid(listing, buyer, 1_000_000).status()).isEqualTo(201);
        setWindow(listing, start, databaseNow());

        String path = auctionPath(listing);
        assertError(request("POST", REVIEWS + "/" + listing.auctionId() + "/unpublish", null, reviewer),
                409, "ENDED");
        var detail = request("GET", path, null, buyer);
        assertThat(detail.status()).isEqualTo(200);
        assertThat(detail.body().path("phase").asString()).isEqualTo("CLOSING");
        assertThat(request("GET", path + "/bids", null, buyer).body().size()).isEqualTo(1);
        assertThat(closingService.closeIfDue(listing.auctionId())).isTrue();
        assertThat(request("GET", path, null, buyer).body().path("phase").asString()).isEqualTo("SOLD");
    }

    @Test
    void reviewerCannotWithdrawAnAuctionOnceItsEndTimeHasPassed() throws Exception {
        // BUG-01 回归：已截止但落槌任务尚未执行的时间窗内，撤销必须被拒绝，结果只能由落槌任务给出。
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        var buyer = signIn("buyer_a");
        var sold = submit(seller, listingForm());
        var unsold = submit(seller, listingForm());
        approve(reviewer, sold);
        approve(reviewer, unsold);

        var now = databaseNow();
        setWindow(sold, now.minusMinutes(1), now.plusMinutes(5));
        assertThat(bid(sold, buyer, 1_000_000).status()).isEqualTo(201);

        setWindow(sold, now.minusMinutes(2), now.minusSeconds(1));
        setWindow(unsold, now.minusMinutes(2), now.minusSeconds(1));
        for (var listing : List.of(sold, unsold)) {
            assertError(request("POST", REVIEWS + "/" + listing.auctionId() + "/unpublish", null, reviewer),
                    409, "ENDED");
            assertThat(jdbc.queryForObject("SELECT status FROM auction WHERE id = ?", String.class,
                    listing.auctionId())).isEqualTo("APPROVED");
        }

        assertThat(closingService.closeIfDue(sold.auctionId())).isTrue();
        assertThat(closingService.closeIfDue(unsold.auctionId())).isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM auction WHERE id = ?", String.class, sold.auctionId()))
                .isEqualTo("SOLD");
        assertThat(jdbc.queryForObject("SELECT status FROM auction WHERE id = ?", String.class, unsold.auctionId()))
                .isEqualTo("UNSOLD");
        for (var listing : List.of(sold, unsold)) {
            assertError(request("POST", REVIEWS + "/" + listing.auctionId() + "/unpublish", null, reviewer),
                    409, "AUCTION_NOT_PUBLISHED");
        }
        var detail = request("GET", auctionPath(sold), null, buyer);
        assertThat(detail.status()).isEqualTo(200);
        assertThat(detail.body().path("phase").asString()).isEqualTo("SOLD");
    }

    private static String search(String path, String keyword) {
        return path + "?keyword=" + encode(keyword);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
