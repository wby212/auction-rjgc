package com.example.propertyauction.auction;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.propertyauction.auction.service.AuctionClosingService;
import com.example.propertyauction.support.AuctionIntegrationSupport;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "auction.closing.interval-ms=100", "auction.anti-sniping.enabled=false"
})
class AuctionClosingIntegrationTest extends AuctionIntegrationSupport {
    @Autowired
    private AuctionClosingService closingService;

    @Test
    void scheduledJobSettlesOneSoldAndOneUnsoldAuction() throws Exception {
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        var first = signIn("buyer_a");
        var second = signIn("buyer_b");
        assertThat(first.cookie()).isNotEqualTo(second.cookie());
        var sold = submit(seller, listingForm());
        var unsold = submit(seller, listingForm());
        approve(reviewer, sold);
        approve(reviewer, unsold);
        var now = databaseNow();
        setWindow(sold, now.minusMinutes(1), now.plusSeconds(4));
        setWindow(unsold, now.minusMinutes(1), now.plusSeconds(4));

        assertThat(bid(sold, first, 1_000_000).status()).isEqualTo(201);
        var raised = bid(sold, second, 1_020_000);
        assertThat(raised.status()).isEqualTo(201);
        var soldView = awaitStatus(sold, first, "SOLD").body();
        var unsoldView = awaitStatus(unsold, first, "UNSOLD").body();
        var result = soldView.path("result");
        assertThat(result.path("outcome").asString()).isEqualTo("SOLD");
        assertThat(result.path("winner")).isEqualTo(raised.body().path("leader"));
        assertThat(result.path("finalPrice")).isEqualTo(raised.body().path("amount"));
        assertThat(soldView.path("minNextPrice").isNull()).isTrue();
        assertThat(unsoldView.path("result").path("outcome").asString()).isEqualTo("UNSOLD");
        assertThat(unsoldView.path("result").path("winner").isNull()).isTrue();
        assertThat(unsoldView.path("result").path("finalPrice").isNull()).isTrue();
        assertThat(unsoldView.path("currentPrice").isNull()).isTrue();

        assertError(bid(sold, first, 1_030_000), 409, "ENDED");
        assertError(bid(unsold, second, 1_000_000), 409, "ENDED");
        assertThat(closingService.closeIfDue(sold.auctionId())).isFalse();
        assertThat(closingService.closeIfDue(unsold.auctionId())).isFalse();
        var history = request("GET", auctionPath(sold) + "/bids", null, first).body();
        assertThat(history.size()).isEqualTo(2);
        assertThat(history.get(1).path("bidId")).isEqualTo(raised.body().path("bidId"));
        assertThat(request("GET", auctionPath(unsold) + "/bids", null, first).body().isEmpty()).isTrue();
        var sellerView = findRow(request("GET", SELLER_LISTINGS, null, seller).body(), "listingId", sold.listingId());
        assertThat(sellerView.path("result")).isEqualTo(result);
    }

    private Response awaitStatus(PostedListing listing, Actor buyer, String status) throws Exception {
        long timeout = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < timeout) {
            var response = request("GET", auctionPath(listing), null, buyer);
            assertThat(response.status()).isEqualTo(200);
            if (status.equals(response.body().path("status").asString())) {
                return response;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Auction " + listing.auctionId() + " did not reach " + status);
    }
}
