package com.example.propertyauction.auction;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.propertyauction.support.AuctionIntegrationSupport;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "auction.closing.enabled=false"
})
class AuctionReadIntegrationTest extends AuctionIntegrationSupport {

    @Test
    void onlyPublishesApprovedAuctionsAndUsesTheSamePhaseForEveryView() throws Exception {
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        var buyer = signIn("buyer_a");
        var listing = submit(seller, listingForm());
        String path = auctionPath(listing);

        assertError(request("GET", AUCTIONS, null, null), 401, "UNAUTHENTICATED");
        assertError(request("GET", AUCTIONS, null, seller), 403, "FORBIDDEN");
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
        assertThat(upcoming.body().path("listingId").asLong()).isEqualTo(listing.listingId());
        assertThat(upcoming.body().path("phase").asString()).isEqualTo("UPCOMING");
        assertThat(upcoming.body().path("minNextPrice").isNull()).isTrue();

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
    }

    private void setWindow(PostedListing listing, LocalDateTime start, LocalDateTime end) {
        jdbc.update("UPDATE auction SET start_at = ?, end_at = ? WHERE id = ?", start, end, listing.auctionId());
    }
}
