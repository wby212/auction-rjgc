package com.example.propertyauction.listing;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.propertyauction.auction.AuctionTime;
import com.example.propertyauction.support.AuctionIntegrationSupport;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.address=127.0.0.1")
class ListingIntegrationTest extends AuctionIntegrationSupport {

    @Test
    void submitsRejectsResubmitsAndApprovesTheSameAuction() throws Exception {
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        var form = listingForm();
        String startInUtc = OffsetDateTime.parse((String) form.get("startAt"))
                .withOffsetSameInstant(ZoneOffset.UTC).toString();
        form.put("startAt", startInUtc);
        var listing = submit(seller, form);
        var second = submit(seller, listingForm());

        var queue = request("GET", REVIEWS + "/pending", null, reviewer);
        assertThat(queue.status()).isEqualTo(200);
        assertThat(ids(queue.body(), "auctionId")).isSorted().contains(listing.auctionId(), second.auctionId());
        var item = findRow(queue.body(), "auctionId", listing.auctionId());
        assertThat(item.path("listingId").asLong()).isEqualTo(listing.listingId());
        assertThat(item.path("sellerId").asLong()).isEqualTo(seller.userId());
        assertThat(item.path("sellerName").asString()).isEqualTo("seller_demo");
        assertThat(item.path("title").asString()).isEqualTo("春和苑 2 栋 301 室");
        assertThat(item.path("startAt").asString()).endsWith("+08:00");
        assertThat(OffsetDateTime.parse(item.path("startAt").asString()).toInstant())
                .isEqualTo(OffsetDateTime.parse(startInUtc).toInstant());

        var rejected = review(reviewer, listing, Map.of("decision", "REJECT", "reason", "  请补充单元号  "));
        assertThat(rejected.status()).isEqualTo(200);
        assertThat(rejected.body().path("status").asString()).isEqualTo("REJECTED");
        assertThat(rejected.body().path("rejectReason").asString()).isEqualTo("请补充单元号");
        assertError(review(reviewer, listing, Map.of("decision", "APPROVE")), 409, "REVIEW_NOT_PENDING");

        var mine = request("GET", SELLER_LISTINGS, null, seller);
        assertThat(mine.status()).isEqualTo(200);
        assertThat(ids(mine.body(), "listingId")).containsSubsequence(second.listingId(), listing.listingId());
        var rejectedView = findRow(mine.body(), "listingId", listing.listingId());
        assertThat(rejectedView.path("phase").asString()).isEqualTo("REJECTED");
        assertThat(rejectedView.path("rejectReason").asString()).isEqualTo("请补充单元号");

        form.put("address", "春和路 18 号 1 单元");
        form.remove("imageUrl");
        var updated = request("PUT", SELLER_LISTINGS + "/" + listing.listingId(), form, seller);
        assertThat(updated.status()).isEqualTo(200);
        assertThat(updated.body().path("listingId").asLong()).isEqualTo(listing.listingId());
        assertThat(updated.body().path("auctionId").asLong()).isEqualTo(listing.auctionId());
        assertThat(updated.body().path("status").asString()).isEqualTo("PENDING");
        assertThat(updated.body().path("rejectReason").isNull()).isTrue();

        var approved = review(reviewer, listing, Map.of("decision", "APPROVE"));
        assertThat(approved.status()).isEqualTo(200);
        assertThat(approved.body().path("status").asString()).isEqualTo("APPROVED");
        assertThat(approved.body().path("rejectReason").isNull()).isTrue();
        assertError(request("PUT", SELLER_LISTINGS + "/" + listing.listingId(), form, seller),
                409, "LISTING_NOT_EDITABLE");

        var view = findRow(request("GET", SELLER_LISTINGS, null, seller).body(), "listingId", listing.listingId());
        assertThat(view.path("address").asString()).isEqualTo("春和路 18 号 1 单元");
        assertThat(view.path("imageUrl").isNull()).isTrue();
        assertThat(view.path("phase").asString()).isEqualTo("UPCOMING");
        assertThat(view.path("result").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM auction WHERE property_id = ?", Long.class,
                listing.listingId())).isEqualTo(1);
    }

    @Test
    void enforcesRoleAndOwnershipBeforeChangingAListing() throws Exception {
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        var buyer = signIn("buyer_a");
        var otherSeller = createTemporarySeller();

        assertError(rawRequest("POST", SELLER_LISTINGS, "{", null), 401, "UNAUTHENTICATED");
        assertError(rawRequest("POST", SELLER_LISTINGS, "{", buyer), 403, "FORBIDDEN");
        assertError(request("GET", REVIEWS + "/pending", null, buyer), 403, "FORBIDDEN");
        var form = listingForm();
        var listing = submit(seller, form);
        assertThat(review(reviewer, listing, Map.of("decision", "REJECT", "reason", "需要补充资料")).status())
                .isEqualTo(200);
        assertError(request("PUT", SELLER_LISTINGS + "/" + listing.listingId(), form, otherSeller),
                403, "FORBIDDEN");
        assertThat(request("GET", SELLER_LISTINGS, null, otherSeller).body().isEmpty()).isTrue();
        assertError(request("PUT", SELLER_LISTINGS + "/" + Long.MAX_VALUE, form, seller), 404, "LISTING_NOT_FOUND");
    }

    @Test
    void rejectsMalformedFieldsAndTimesWithoutCreatingAProperty() throws Exception {
        var seller = signIn("seller_demo");
        var form = listingForm();
        String title = "listing_test_" + UUID.randomUUID();
        form.put("title", title);
        form.put("step", "10000");
        assertInvalidField(request("POST", SELLER_LISTINGS, form, seller), "step");
        form.put("step", 1.5);
        assertInvalidField(request("POST", SELLER_LISTINGS, form, seller), "step");
        form.put("step", 10_000);
        form.put("area", 0);
        assertInvalidField(request("POST", SELLER_LISTINGS, form, seller), "area");
        form.put("area", 89.5);
        form.put("startAt", databaseNow().plusMinutes(2).toString());
        assertInvalidField(request("POST", SELLER_LISTINGS, form, seller), "startAt");
        form.put("startAt", AuctionTime.format(databaseNow().minusMinutes(1)));
        assertInvalidField(request("POST", SELLER_LISTINGS, form, seller), "startAt");
        form.put("startAt", AuctionTime.format(databaseNow().plusMinutes(2)));
        form.put("endAt", AuctionTime.format(databaseNow().plusMinutes(1)));
        assertInvalidField(request("POST", SELLER_LISTINGS, form, seller), "endAt");
        assertInvalidField(request("PUT", SELLER_LISTINGS + "/abc", listingForm(), seller), "listingId");
        assertInvalidField(request("PUT", SELLER_LISTINGS + "/0", listingForm(), seller), "listingId");
        assertInvalidField(rawRequest("POST", SELLER_LISTINGS, "{", seller), "body");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM property WHERE title = ?", Long.class, title))
                .isZero();
    }

    @Test
    void keepsAnExpiredPendingAuctionInTheQueueUntilRejected() throws Exception {
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        var listing = submit(seller, listingForm());
        jdbc.update("UPDATE auction SET start_at = NOW(6) - INTERVAL 1 SECOND WHERE id = ?", listing.auctionId());
        assertInvalidField(review(reviewer, listing, Map.of("decision", "REJECT", "reason", " ")), "reason");
        assertInvalidField(review(reviewer, listing, Map.of("decision", "OTHER")), "decision");
        assertError(review(reviewer, listing, Map.of("decision", "APPROVE")), 409, "START_TIME_PASSED");
        var queue = request("GET", REVIEWS + "/pending", null, reviewer);
        assertThat(ids(queue.body(), "auctionId")).contains(listing.auctionId());
        assertThat(review(reviewer, listing, Map.of("decision", "REJECT", "reason", "请重新排期")).status())
                .isEqualTo(200);
    }
}
