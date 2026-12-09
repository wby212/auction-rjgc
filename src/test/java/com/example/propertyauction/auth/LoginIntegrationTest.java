package com.example.propertyauction.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.propertyauction.auth.session.SessionAuthorization;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * Uses the local MySQL database initialized with db/schema.sql and db/demo-user.sql.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.address=127.0.0.1")
@Import(LoginIntegrationTest.ProbeConfiguration.class)
class LoginIntegrationTest {

    private static final String DEMO_USERNAME = "buyer_a";
    private static final String DEMO_PASSWORD = "demo-password";
    private static final String PROBE_PATH = "/__test/roles/";

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void signsInAndSendsTheSessionCookie() throws Exception {
        var response = login(DEMO_USERNAME, DEMO_PASSWORD, null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertLoginHeaders(response);
        var body = json.readTree(response.body());
        assertThat(body.size()).isEqualTo(3);
        assertThat(body.path("userId").asLong()).isPositive();
        assertThat(body.path("username").asString()).isEqualTo(DEMO_USERNAME);
        assertThat(body.path("role").asString()).isEqualTo("BIDDER");

        assertThat(response.headers().firstValue("Set-Cookie"))
                .hasValueSatisfying(cookie -> assertThat(cookie)
                        .startsWith("JSESSIONID=")
                        .contains("; Path=/", "; HttpOnly", "; SameSite=Lax")
                        .doesNotContain("; Secure"));
    }

    @Test
    void signsInAsSellerAndReviewer() throws Exception {
        String passwordHash = new BCryptPasswordEncoder().encode(DEMO_PASSWORD);
        for (String role : List.of("SELLER", "REVIEWER")) {
            String username = "login_test_" + UUID.randomUUID();
            jdbc.update("INSERT INTO app_user (username, password_hash, role) VALUES (?, ?, ?)",
                    username, passwordHash, role);
            try {
                var response = login(username, DEMO_PASSWORD, null);
                assertThat(response.statusCode()).isEqualTo(200);
                var body = json.readTree(response.body());
                assertThat(body.path("username").asString()).isEqualTo(username);
                assertThat(body.path("role").asString()).isEqualTo(role);
                assertSignedInAs(checkRole(role, sessionCookie(response)), body.path("userId").asLong());
            } finally {
                jdbc.update("DELETE FROM app_user WHERE username = ?", username);
            }
        }
    }

    @Test
    void rejectsWrongPasswordsAndUnknownAccountsWithTheSameResponse() throws Exception {
        var wrongPassword = login(DEMO_USERNAME, "wrong-password", null);
        var unknownUser = login("no_such_login_test_account", DEMO_PASSWORD, null);

        assertError(wrongPassword, 401, "INVALID_CREDENTIALS");
        assertError(unknownUser, 401, "INVALID_CREDENTIALS");
        assertLoginHeaders(wrongPassword);
        assertThat(json.readTree(wrongPassword.body())).isEqualTo(json.readTree(unknownUser.body()));
    }

    @Test
    void rejectsEmptyBlankAndNumericLoginParametersBeforeAuthentication() throws Exception {
        var emptyPassword = login(DEMO_USERNAME, "", null);
        var blankPassword = login(DEMO_USERNAME, "   ", null);
        var numericPassword = login(DEMO_USERNAME, 12345, null);

        for (var response : List.of(emptyPassword, blankPassword, numericPassword)) {
            assertError(response, 400, "INVALID_ARGUMENT");
            assertThat(json.readTree(response.body()).path("field").asString()).isEqualTo("password");
            assertLoginHeaders(response);
        }
        var blankUsername = login("   ", DEMO_PASSWORD, null);
        assertError(blankUsername, 400, "INVALID_ARGUMENT");
        assertThat(json.readTree(blankUsername.body()).path("field").asString()).isEqualTo("username");
    }

    @Test
    void locksLoginForTenMinutesAfterFiveConsecutiveFailures() throws Exception {
        String username = "login_test_" + UUID.randomUUID();
        String passwordHash = new BCryptPasswordEncoder().encode(DEMO_PASSWORD);
        jdbc.update("INSERT INTO app_user (username, password_hash, role) VALUES (?, ?, 'BIDDER')",
                username, passwordHash);
        try {
            assertError(login(username, "wrong", null), 401, "INVALID_CREDENTIALS");
            assertThat(login(username, DEMO_PASSWORD, null).statusCode()).isEqualTo(200);

            for (int i = 0; i < 4; i++) {
                assertError(login(username, "wrong", null), 401, "INVALID_CREDENTIALS");
            }
            var fifth = login(username, "wrong", null);
            assertError(fifth, 429, "LOGIN_LOCKED");
            assertLoginHeaders(fifth);
            assertThat(fifth.headers().firstValue("Retry-After")).hasValue("600");
            var lockedUntil = jdbc.queryForObject("SELECT login_locked_until FROM app_user WHERE username = ?",
                    java.time.LocalDateTime.class, username);

            var locked = login(username, DEMO_PASSWORD, null);
            assertError(locked, 429, "LOGIN_LOCKED");
            assertThat(locked.headers().firstValue("Set-Cookie")).isEmpty();
            assertThat(jdbc.queryForObject("SELECT login_locked_until FROM app_user WHERE username = ?",
                    java.time.LocalDateTime.class, username)).isEqualTo(lockedUntil);

            jdbc.update("UPDATE app_user SET login_locked_until = NOW(6) - INTERVAL 1 SECOND WHERE username = ?",
                    username);
            assertError(login(username, "wrong", null), 401, "INVALID_CREDENTIALS");
            assertThat(login(username, DEMO_PASSWORD, null).statusCode()).isEqualTo(200);
            assertThat(jdbc.queryForObject("SELECT failed_login_attempts FROM app_user WHERE username = ?",
                    Integer.class, username)).isZero();
        } finally {
            jdbc.update("DELETE FROM app_user WHERE username = ?", username);
        }
    }

    private static void assertLoginHeaders(HttpResponse<String> response) {
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(response.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
    }

    @Test
    void checksRoleAndRotatesTheSessionOnSignInAgain() throws Exception {
        var firstLogin = login(DEMO_USERNAME, DEMO_PASSWORD, null);
        assertThat(firstLogin.statusCode()).isEqualTo(200);
        long userId = json.readTree(firstLogin.body()).path("userId").asLong();
        String originalCookie = sessionCookie(firstLogin);

        assertError(checkRole("BIDDER", null), 401, "UNAUTHENTICATED");
        assertError(checkRole("REVIEWER", originalCookie), 403, "FORBIDDEN");
        assertSignedInAs(checkRole("BIDDER", originalCookie), userId);

        var secondLogin = login(DEMO_USERNAME, DEMO_PASSWORD, originalCookie);
        assertThat(secondLogin.statusCode()).isEqualTo(200);
        String newCookie = sessionCookie(secondLogin);
        assertThat(newCookie).isNotEqualTo(originalCookie);
        assertError(checkRole("BIDDER", originalCookie), 401, "UNAUTHENTICATED");
        assertSignedInAs(checkRole("BIDDER", newCookie), userId);
    }

    private HttpResponse<String> login(String username, Object password, String cookie) throws Exception {
        var body = json.writeValueAsString(Map.of("username", username, "password", password));
        return client.send(request("/api/login", cookie)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> checkRole(String role, String cookie) throws Exception {
        return client.send(request(PROBE_PATH + role, cookie).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder request(String path, String cookie) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10));
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        return request;
    }

    private void assertError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        var body = json.readTree(response.body());
        assertThat(body.path("code").asString()).isEqualTo(code);
        assertThat(body.path("message").asString()).isNotBlank();
        assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
    }

    private void assertSignedInAs(HttpResponse<String> response, long userId) {
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body()).path("userId").asLong()).isEqualTo(userId);
    }

    private String sessionCookie(HttpResponse<String> response) {
        String header = response.headers().firstValue("Set-Cookie").orElseThrow();
        return header.split(";", 2)[0];
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfiguration {
        @Bean
        RoleProbeController roleProbeController(SessionAuthorization authorization) {
            return new RoleProbeController(authorization);
        }
    }

    @RestController
    @TestComponent
    static class RoleProbeController {
        private final SessionAuthorization authorization;

        RoleProbeController(SessionAuthorization authorization) {
            this.authorization = authorization;
        }

        @GetMapping(PROBE_PATH + "{role}")
        Map<String, Long> checkRole(HttpServletRequest request, @PathVariable("role") String role) {
            return Map.of("userId", authorization.requireRole(request, role));
        }
    }
}
