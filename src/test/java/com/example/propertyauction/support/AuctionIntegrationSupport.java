package com.example.propertyauction.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.propertyauction.auction.AuctionTime;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public abstract class AuctionIntegrationSupport {
    protected static final String SELLER_LISTINGS = "/api/seller/listings";
    protected static final String REVIEWS = "/api/reviews";
    protected static final String AUCTIONS = "/api/auctions";
    protected static final String DEMO_PASSWORD = "demo-password";

    @LocalServerPort
    private int port;

    @Autowired
    protected JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private final JsonMapper json = JsonMapper.builder().build();
    private final List<PostedListing> postedListings = new ArrayList<>();
    private final List<String> temporaryUsers = new ArrayList<>();

    @AfterEach
    void cleanFixtures() {
        try {
            for (var listing : postedListings) {
                jdbc.update("DELETE FROM bid WHERE auction_id = ?", listing.auctionId());
                jdbc.update("DELETE FROM auction WHERE id = ?", listing.auctionId());
                jdbc.update("DELETE FROM property WHERE id = ?", listing.listingId());
            }
            for (String username : temporaryUsers) {
                jdbc.update("DELETE FROM app_user WHERE username = ?", username);
            }
        } finally {
            client.close();
        }
    }

    protected Actor signIn(String username) throws Exception {
        var result = request("POST", "/api/login", Map.of("username", username, "password", DEMO_PASSWORD), null);
        assertThat(result.status()).as("sign-in response for %s: %s", username, result.body()).isEqualTo(200);
        String cookie = result.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        return new Actor(result.body().path("userId").asLong(), cookie);
    }

    protected Actor createTemporarySeller() throws Exception {
        String username = "listing_test_" + UUID.randomUUID();
        String hash = new BCryptPasswordEncoder().encode(DEMO_PASSWORD);
        jdbc.update("INSERT INTO app_user (username, password_hash, role) VALUES (?, ?, 'SELLER')", username, hash);
        temporaryUsers.add(username);
        return signIn(username);
    }

    protected LocalDateTime databaseNow() {
        return jdbc.queryForObject("SELECT NOW(6)", LocalDateTime.class);
    }

    protected Map<String, Object> listingForm() {
        var start = databaseNow().plusMinutes(5);
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("title", "  春和苑 2 栋 301 室  ");
        form.put("address", "春和路 18 号");
        form.put("layout", "三室两厅");
        form.put("area", 89.5);
        form.put("imageUrl", "/images/example.jpg");
        form.put("startPrice", 1_000_000);
        form.put("step", 10_000);
        form.put("startAt", AuctionTime.format(start));
        form.put("endAt", AuctionTime.format(start.plusMinutes(10)));
        return form;
    }

    protected PostedListing submit(Actor seller, Map<String, ?> form) throws Exception {
        var result = request("POST", SELLER_LISTINGS, form, seller);
        assertThat(result.status()).as("submit response: %s", result.body()).isEqualTo(201);
        assertThat(result.body().path("status").asString()).isEqualTo("PENDING");
        var listing = new PostedListing(result.body().path("listingId").asLong(),
                result.body().path("auctionId").asLong());
        postedListings.add(listing);
        assertThat(listing.listingId()).isPositive();
        assertThat(listing.auctionId()).isPositive();
        return listing;
    }

    protected Response review(Actor reviewer, PostedListing listing, Map<String, String> form) throws Exception {
        return request("POST", REVIEWS + "/" + listing.auctionId(), form, reviewer);
    }

    protected void approve(Actor reviewer, PostedListing listing) throws Exception {
        var result = review(reviewer, listing, Map.of("decision", "APPROVE"));
        assertThat(result.status()).as("approve response: %s", result.body()).isEqualTo(200);
    }

    protected static String auctionPath(PostedListing listing) {
        return AUCTIONS + "/" + listing.auctionId();
    }

    protected void setWindow(PostedListing listing, LocalDateTime start, LocalDateTime end) {
        jdbc.update("UPDATE auction SET start_at = ?, end_at = ? WHERE id = ?", start, end, listing.auctionId());
    }

    protected Response bid(PostedListing listing, Actor bidder, long amount) throws Exception {
        return request("POST", auctionPath(listing) + "/bids", Map.of("amount", amount), bidder);
    }

    protected Response request(String method, String path, Object body, Actor actor) throws Exception {
        return rawRequest(method, path, body == null ? null : json.writeValueAsString(body), actor);
    }

    protected Response rawRequest(String method, String path, String body, Actor actor) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15));
        if (actor != null) {
            request.header("Cookie", actor.cookie());
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        var response = client.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        return new Response(response.statusCode(), json.readTree(response.body()), response.headers());
    }

    protected static void assertError(Response result, int status, String code) {
        assertThat(result.status()).as("response: %s", result.body()).isEqualTo(status);
        assertThat(result.body().path("code").asString()).isEqualTo(code);
        assertThat(result.body().path("message").asString()).isNotBlank();
    }

    protected static void assertInvalidField(Response result, String field) {
        assertError(result, 400, "INVALID_ARGUMENT");
        assertThat(result.body().path("field").asString()).isEqualTo(field);
    }

    protected static List<Long> ids(JsonNode array, String field) {
        List<Long> result = new ArrayList<>();
        for (var entry : array) {
            result.add(entry.path(field).asLong());
        }
        return result;
    }

    protected static JsonNode findRow(JsonNode array, String field, long id) {
        for (var entry : array) {
            if (entry.path(field).asLong() == id) {
                return entry;
            }
        }
        throw new AssertionError("Missing " + field + " " + id + " in " + array);
    }

    protected record Actor(long userId, String cookie) {
    }

    protected record PostedListing(long listingId, long auctionId) {
    }

    protected record Response(int status, JsonNode body, HttpHeaders headers) {
    }
}
