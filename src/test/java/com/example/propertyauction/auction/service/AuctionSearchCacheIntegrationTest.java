package com.example.propertyauction.auction.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.propertyauction.auction.AuctionSearch;
import com.example.propertyauction.auction.persistence.AuctionReadMapper;
import com.example.propertyauction.support.AuctionIntegrationSupport;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "auction.closing.enabled=false", "auction.search-cache.enabled=true"
})
@EnabledIfEnvironmentVariable(named = "AUCTION_RUN_REDIS_TESTS", matches = "true")
class AuctionSearchCacheIntegrationTest extends AuctionIntegrationSupport {
    private static final String PREFIX = "auction-rjgc:test:" + UUID.randomUUID();

    @Autowired
    private AuctionSearchCache cache;

    @Autowired
    private AuctionReadMapper auctions;

    @Autowired
    private StringRedisTemplate redis;

    @DynamicPropertySource
    static void redisNamespace(DynamicPropertyRegistry properties) {
        properties.add("auction.search-cache.key-prefix", () -> PREFIX);
    }

    @Test
    void cachesFilteredIdsAndReadsLivePricesUntilWithdrawal() throws Exception {
        var seller = signIn("seller_demo");
        var reviewer = signIn("reviewer_demo");
        var buyer = signIn("buyer_a");
        var form = listingForm();
        String title = "redis-test-" + UUID.randomUUID();
        form.put("title", title);
        var listing = submit(seller, form);
        String path = AUCTIONS + "?title=" + title;
        var search = AuctionSearch.from(Map.of("title", title));

        String pendingKey = cache.key(auctions.catalogRevision(), search);
        assertThat(request("GET", path, null, buyer).body().isEmpty()).isTrue();
        assertThat(cache.getIds(pendingKey)).hasValueSatisfying(ids -> assertThat(ids).isEmpty());
        approve(reviewer, listing);
        var now = databaseNow();
        setWindow(listing, now.minusMinutes(1), now.plusMinutes(5));
        String approvedKey = cache.key(auctions.catalogRevision(), search);
        assertThat(approvedKey).isNotEqualTo(pendingKey);
        assertThat(ids(request("GET", path, null, buyer).body(), "auctionId")).containsExactly(listing.auctionId());
        assertThat(cache.getIds(approvedKey)).hasValueSatisfying(ids -> assertThat(ids).containsExactly(listing.auctionId()));
        assertThat(redis.getExpire(approvedKey, TimeUnit.MILLISECONDS)).isBetween(1L, 30_000L);

        assertThat(bid(listing, buyer, 1_000_000).status()).isEqualTo(201);
        var market = request("GET", path, null, buyer).body().get(0);
        assertThat(market.path("currentPrice").asLong()).isEqualTo(1_000_000);
        assertThat(market.path("phase").asString()).isEqualTo("OPEN");
        assertThat(request("GET", path + "&minArea=100", null, buyer).body().isEmpty()).isTrue();

        assertThat(request("POST", REVIEWS + "/" + listing.auctionId() + "/unpublish", null, reviewer).status())
                .isEqualTo(200);
        assertThat(cache.key(auctions.catalogRevision(), search)).isNotEqualTo(approvedKey);
        assertThat(request("GET", path, null, buyer).body().isEmpty()).isTrue();
    }
}
