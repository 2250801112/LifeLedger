package com.lifeledger.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import reactor.netty.channel.AbortedException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayHttpTest {

    private static final String REQUEST_ID = "X-Request-Id";
    private static final String ISSUER = "lifeledger-gateway-test";
    private static final RSAKey KEY = generateKey();
    private static final String LEDGERS = "/api/v1/ledgers";
    private static final AtomicInteger WRITES_WITH_LOST_RESPONSE = new AtomicInteger();
    private static final HttpServer USER = startUpstream("user");
    private static final HttpServer LEDGER = startUpstream("ledger");
    private static final HttpServer ANALYSIS = startUpstream("analysis");
    private static final HttpServer NOTIFICATION = startUpstream("notification");
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws Exception {
        String publicKey = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(KEY.toRSAPublicKey().getEncoded());
        Path pem = Files.createTempFile("lifeledger-gateway-public-", ".pem");
        Files.writeString(pem, "-----BEGIN PUBLIC KEY-----\n" + publicKey + "\n-----END PUBLIC KEY-----\n");
        pem.toFile().deleteOnExit();
        registry.add("spring.security.oauth2.resourceserver.jwt.public-key-location", () -> pem.toUri().toString());
        registry.add("lifeledger.jwt.issuer", () -> ISSUER);
        registry.add("spring.cloud.gateway.httpclient.response-timeout", () -> "2s");
        registry.add("lifeledger.gateway.user-uri", () -> upstreamUri(USER));
        registry.add("lifeledger.gateway.ledger-uri", () -> upstreamUri(LEDGER));
        registry.add("lifeledger.gateway.analysis-uri", () -> upstreamUri(ANALYSIS));
        registry.add("lifeledger.gateway.notification-uri", () -> upstreamUri(NOTIFICATION));
    }

    @AfterAll
    static void stopUpstreams() {
        USER.stop(0);
        LEDGER.stop(0);
        ANALYSIS.stop(0);
        NOTIFICATION.stop(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"register", "login", "refresh"})
    void forwardsAuthRequestsAndCookies(String operation) throws Exception {
        String path = "/api/v1/auth/" + operation;
        HttpResponse<String> response = request("POST", path, null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(path + "|lifeledger_refresh=previous|{}");
        assertThat(response.headers().firstValue("X-Upstream")).contains("user");
        assertThat(response.headers().firstValue("Set-Cookie"))
                .contains("lifeledger_refresh=next; Path=/api/v1/auth; HttpOnly; SameSite=Strict");
        assertThat(response.headers().allValues(REQUEST_ID)).hasSize(1);
        String requestId = response.headers().firstValue(REQUEST_ID).orElseThrow();
        assertThat(requestId).matches("[0-9a-f-]{36}").isNotEqualTo("client-provided-id");
        assertThat(response.headers().firstValue("X-Upstream-Request-Id")).contains(requestId);
    }

    @Test
    void requiresBearerTokenForLedgers() throws Exception {
        assertError(request("GET", "/api/v1/ledgers", null), 401, "UNAUTHENTICATED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST"})
    void forwardsOriginalBearerForAuthenticatedLedgerRequests(String method) throws Exception {
        String token = sign(KEY, ISSUER, "lifeledger-api", "1", Instant.now().plusSeconds(300));
        HttpResponse<String> response = request(method, LEDGERS + "?sample=1", token);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).startsWith(LEDGERS + "?sample=1|");
        assertThat(response.headers().firstValue("X-Upstream")).contains("ledger");
        assertThat(response.headers().firstValue("X-Upstream-Authorization")).contains("Bearer " + token);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST"})
    void forwardsAccountOperationsOnlyWithVerifiedBearer(String method) throws Exception {
        String path = LEDGERS + "/15/accounts";
        assertError(request(method, path, null), 401, "UNAUTHENTICATED");
        String token = sign(KEY, ISSUER, "lifeledger-api", "1", Instant.now().plusSeconds(300));
        HttpResponse<String> response = request(method, path, token);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).startsWith(path + "|");
        assertThat(response.headers().firstValue("X-Upstream")).contains("ledger");
        assertThat(response.headers().firstValue("X-Upstream-Authorization")).contains("Bearer " + token);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST"})
    void forwardsCategoryOperationsOnlyWithVerifiedBearer(String method) throws Exception {
        String path = LEDGERS + "/15/categories";
        assertError(request(method, path, null), 401, "UNAUTHENTICATED");
        String token = sign(KEY, ISSUER, "lifeledger-api", "1", Instant.now().plusSeconds(300));
        HttpResponse<String> response = request(method, path, token);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).startsWith(path + "|");
        assertThat(response.headers().firstValue("X-Upstream")).contains("ledger");
        assertThat(response.headers().firstValue("X-Upstream-Authorization")).contains("Bearer " + token);
    }

    @ParameterizedTest
    @CsvSource({"GET,/api/v1/ledgers/15/records?type=EXPENSE", "POST,/api/v1/ledgers/15/records",
            "PUT,/api/v1/records/19", "DELETE,/api/v1/records/19?version=2",
            "POST,/api/v1/imports/19/confirm", "POST,/api/v1/imports/19/retry"})
    void forwardsRecordOperationsOnlyWithVerifiedBearer(String method, String path) throws Exception {
        assertError(request(method, path, null), 401, "UNAUTHENTICATED");
        String token = sign(KEY, ISSUER, "lifeledger-api", "1", Instant.now().plusSeconds(300));
        HttpResponse<String> response = request(method, path, token);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).startsWith(path + "|");
        assertThat(response.headers().firstValue("X-Upstream")).contains("ledger");
        assertThat(response.headers().firstValue("X-Upstream-Authorization")).contains("Bearer " + token);
    }

    @ParameterizedTest
    @CsvSource({"GET,/api/v1/ledgers/15/overview,analysis",
            "GET,/api/v1/ledgers/15/statistics?month=2026-12,analysis",
            "GET,/api/v1/ledgers/15/budgets?month=2026-12,analysis",
            "POST,/api/v1/ledgers/15/budgets,analysis", "PUT,/api/v1/ledgers/15/budgets/6,analysis",
            "GET,/api/v1/notifications?beforeId=10,notification", "PATCH,/api/v1/notifications/6,notification"})
    void forwardsAnalysisAndNotificationsOnlyWithVerifiedBearer(String method, String path, String upstream)
            throws Exception {
        assertError(request(method, path, null), 401, "UNAUTHENTICATED");
        String token = sign(KEY, ISSUER, "lifeledger-api", "1", Instant.now().plusSeconds(300));
        HttpResponse<String> response = request(method, path, token);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).startsWith(path + "|");
        assertThat(response.headers().firstValue("X-Upstream")).contains(upstream);
        assertThat(response.headers().firstValue("X-Upstream-Authorization")).contains("Bearer " + token);
    }

    @Test
    void keepsLedgerOwnershipCheckOffTheGateway() throws Exception {
        String token = sign(KEY, ISSUER, "lifeledger-api", "1", Instant.now().plusSeconds(300));
        assertThat(request("GET", "/internal/v1/ledgers/15/access?projection=true", token).statusCode())
                .isEqualTo(404);
    }

    @Test
    void rejectsInvalidTokensBeforeForwarding() throws Exception {
        Instant future = Instant.now().plusSeconds(300);
        for (String token : new String[]{"malformed", sign(generateKey(), ISSUER, "lifeledger-api", "1", future),
                sign(KEY, "foreign-issuer", "lifeledger-api", "1", future),
                sign(KEY, ISSUER, "foreign-audience", "1", future),
                sign(KEY, ISSUER, "lifeledger-api", "1", Instant.now().minusSeconds(300)),
                sign(KEY, ISSUER, "lifeledger-api", "9223372036854775808", future),
                sign(KEY, ISSUER, "lifeledger-api", "1", null)}) {
            HttpResponse<String> response = request("GET", LEDGERS, token);
            assertError(response, 401, "UNAUTHENTICATED");
            assertThat(response.headers().firstValue("WWW-Authenticate")).contains("Bearer");
            assertThat(response.headers().firstValue("X-Upstream")).isEmpty();
        }
    }

    @Test
    void reportsUnavailableUpstream() throws Exception {
        assertError(request("POST", "/api/v1/auth/login?timeout", null), 503, "DEPENDENCY_UNAVAILABLE");
    }

    @Test
    void doesNotRetryWhenUpstreamWritesAndDisconnectsBeforeReplying() throws Exception {
        assertError(request("POST", "/api/v1/auth/register?disconnect", null), 503, "DEPENDENCY_UNAVAILABLE");
        assertThat(WRITES_WITH_LOST_RESPONSE).hasValue(1);
    }

    @Test
    void reportsUpstreamConnectionClosedBeforeSend() throws Exception {
        assertError(request("POST", "/api/v1/auth/login?closed-before-send", null), 503, "DEPENDENCY_UNAVAILABLE");
    }

    @Test
    void rejectsAnUnregisteredMethod() throws Exception {
        assertError(request("GET", "/api/v1/auth/login", null), 404, "NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/auth/unknown", "/api/v1/auth/login/", "/api/v1/ledgers/",
            "/api/v1/ledgers/1/categories/", "/api/v1/ledgers/1/categories/2", "/api/v1/ledgers/1/accounts/", "/api/v1/ledgers/1/accounts/2", "/v3/api-docs", "/actuator", "/internal/check"})
    void returnsNotFoundForUnregisteredRoutes(String path) throws Exception {
        assertError(request("POST", path, null), 404, "NOT_FOUND");
    }

    @Test
    void rendersJsonWhenBrowserAcceptsHtml() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/internal/check"))
                .timeout(Duration.ofSeconds(10)).header("Accept", "text/html,application/xhtml+xml").GET().build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.headers().firstValue("Content-Type")).contains("application/json");
        assertError(response, 404, "NOT_FOUND");
    }

    @Test
    void exposesLocalHealthEndpoint() throws Exception {
        HttpResponse<String> response = request("GET", "/actuator/health", null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(response.body()).get("status").asText()).isEqualTo("UP");
    }

    private HttpResponse<String> request(String method, String path, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .header(REQUEST_ID, "client-provided-id")
                .header("Cookie", "lifeledger_refresh=previous")
                .header("Content-Type", "application/json");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return HTTP.send(request.method(method, method.equals("POST")
                ? HttpRequest.BodyPublishers.ofString("{}") : HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void assertError(HttpResponse<String> response, int status, String code) throws IOException {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(JSON.readTree(response.body()).get("code").asText()).isEqualTo(code);
        assertThat(JSON.readTree(response.body()).get("requestId").asText())
                .isEqualTo(response.headers().firstValue(REQUEST_ID).orElseThrow());
    }

    private static HttpServer startUpstream(String name) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> respond(name, exchange));
            server.start();
            return server;
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    private static String upstreamUri(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).generate();
        } catch (JOSEException error) {
            throw new IllegalStateException(error);
        }
    }

    private static String sign(RSAKey key, String issuer, String audience, String subject, Instant expiry)
            throws JOSEException {
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder().issuer(issuer).audience(audience).subject(subject);
        if (expiry != null) {
            claims.expirationTime(Date.from(expiry));
        }
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims.build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private static void respond(String name, HttpExchange exchange) throws IOException {
        try {
            if ("timeout".equals(exchange.getRequestURI().getQuery())) {
                awaitGatewayTimeout();
                return;
            }
            if ("disconnect".equals(exchange.getRequestURI().getQuery())) {
                exchange.getRequestBody().readAllBytes();
                WRITES_WITH_LOST_RESPONSE.incrementAndGet();
                return;
            }
            String requestId = exchange.getRequestHeaders().getFirst(REQUEST_ID);
            exchange.getResponseHeaders().set("X-Upstream", name);
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            if (authorization != null) {
                exchange.getResponseHeaders().set("X-Upstream-Authorization", authorization);
            }
            exchange.getResponseHeaders().set(REQUEST_ID, requestId);
            exchange.getResponseHeaders().set("X-Upstream-Request-Id", requestId);
            exchange.getResponseHeaders().set("Set-Cookie",
                    "lifeledger_refresh=next; Path=/api/v1/auth; HttpOnly; SameSite=Strict");
            String cookie = exchange.getRequestHeaders().getFirst("Cookie");
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] bytes = (exchange.getRequestURI().toString() + "|" + cookie + "|" + body)
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        } finally {
            exchange.close();
        }
    }

    private static void awaitGatewayTimeout() throws IOException {
        try {
            Thread.sleep(2500);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException(error);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ConnectionFailureConfiguration {

        @Bean
        HttpClientCustomizer simulateConnectionClosedBeforeSend() {
            return client -> client.doOnRequest((request, connection) -> {
                if (request.uri().endsWith("?closed-before-send")) {
                    throw AbortedException.beforeSend();
                }
            });
        }
    }
}
