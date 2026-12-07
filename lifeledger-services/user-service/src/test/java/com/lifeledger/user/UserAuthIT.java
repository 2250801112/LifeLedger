package com.lifeledger.user;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles("api-docs")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UserAuthIT {

    private static final String ISSUER = "https://issuer.example.test";
    private static final KeyPair SIGNING_KEYS = generateKeyPair();

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.13")
            .withDatabaseName("user_db");

    @TempDir
    static Path keyDirectory;

    @LocalServerPort
    private int port;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws IOException {
        Path privateKey = writePem("PRIVATE KEY", SIGNING_KEYS.getPrivate().getEncoded(), "private.pem");
        Path publicKey = writePem("PUBLIC KEY", SIGNING_KEYS.getPublic().getEncoded(), "public.pem");
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("lifeledger.jwt.issuer", () -> ISSUER);
        registry.add("lifeledger.jwt.private-key-location", () -> privateKey.toUri().toString());
        registry.add("lifeledger.jwt.public-key-location", () -> publicKey.toUri().toString());
    }

    @Test
    void registersAuthenticatesAndRotatesRefreshCookie() throws Exception {
        String password = UUID.randomUUID().toString();
        String credentials = json.writeValueAsString(Map.of("username", "First_User", "password", password));
        HttpResponse<String> registered = post("register", credentials, null, "application/json");

        assertThat(registered.statusCode()).isEqualTo(201);
        JsonNode account = json.readTree(registered.body());
        assertThat(account.path("username").asText()).isEqualTo("first_user");
        String ownerId = account.path("id").asText();
        assertThat(jdbc.queryForObject("SELECT password_hash FROM user_account WHERE id = ?", String.class,
                Long.parseLong(ownerId))).startsWith("$2").doesNotContain(password);

        HttpResponse<String> loggedIn = post("login", credentials, null, "application/json");
        assertThat(loggedIn.statusCode()).isEqualTo(200);
        String initialAccessId = assertAccessToken(loggedIn, ownerId);
        String cookie = loggedIn.headers().firstValue("set-cookie").orElseThrow();
        assertThat(cookie).contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/api/v1/auth");
        String credential = cookie.split(";", 2)[0];
        assertThat(jdbc.queryForObject("SELECT token_hash FROM refresh_token WHERE user_id = ?", String.class,
                Long.parseLong(ownerId))).hasSize(64).isNotEqualTo(credential.split("=", 2)[1]);

        assertThat(post("refresh", "{}", credential, "text/plain").statusCode()).isEqualTo(415);
        HttpResponse<String> refreshed = post("refresh", "{}", credential, "application/json");
        assertThat(refreshed.statusCode()).isEqualTo(200);
        assertThat(assertAccessToken(refreshed, ownerId)).isNotEqualTo(initialAccessId);
        assertThat(refreshed.headers().firstValue("set-cookie").orElseThrow()).doesNotStartWith(credential + ";");
        assertThat(post("refresh", "{}", credential, "application/json").statusCode()).isEqualTo(401);

        String rotated = refreshed.headers().firstValue("set-cookie").orElseThrow().split(";", 2)[0];
        HttpRequest concurrentRefresh = request("refresh", "{}", rotated, "application/json");
        var first = http.sendAsync(concurrentRefresh, HttpResponse.BodyHandlers.ofString());
        var second = http.sendAsync(concurrentRefresh, HttpResponse.BodyHandlers.ofString());
        assertThat(List.of(first.get().statusCode(), second.get().statusCode())).containsExactlyInAnyOrder(200, 401);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_token WHERE user_id = ? AND revoked_at IS NULL",
                Long.class, Long.parseLong(ownerId))).isEqualTo(1L);
    }

    @Test
    void rejectsDuplicateAccountsAndInvalidCredentials() throws Exception {
        String credentials = json.writeValueAsString(Map.of("username", "duplicate", "password", UUID.randomUUID().toString()));
        assertThat(post("register", credentials, null, "application/json").statusCode()).isEqualTo(201);
        assertThat(post("register", credentials, null, "application/json").statusCode()).isEqualTo(409);
        String wrongPassword = json.writeValueAsString(Map.of("username", "duplicate", "password", UUID.randomUUID().toString()));
        assertThat(post("login", wrongPassword, null, "application/json").statusCode()).isEqualTo(401);
        assertThat(post("register", "{}", null, "application/json").statusCode()).isEqualTo(400);
        String nonAsciiUsername = json.writeValueAsString(Map.of("username", "\u212Aey", "password", UUID.randomUUID().toString()));
        assertThat(post("register", nonAsciiUsername, null, "application/json").statusCode()).isEqualTo(400);
        String malformedPassword = "{\"username\":\"invalid_utf8\",\"password\":\"abcdefghijk\\ud800\"}";
        assertThat(post("register", malformedPassword, null, "application/json").statusCode()).isEqualTo(400);
    }

    @Test
    void documentsRefreshAsJsonWithBrowserManagedCookie() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v3/api-docs"))
                .timeout(Duration.ofSeconds(10)).GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode refresh = json.readTree(response.body()).at("/paths/~1api~1v1~1auth~1refresh/post");
        assertThat(refresh.at("/requestBody/content/application~1json/schema/type").asText()).isEqualTo("object");
        assertThat(refresh.path("parameters").isEmpty()).isTrue();
    }

    private HttpResponse<String> post(String action, String body, String cookie, String contentType)
            throws IOException, InterruptedException {
        return http.send(request(action, body, cookie, contentType), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(String action, String body, String cookie, String contentType) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/" + action))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        return request.build();
    }

    private String assertAccessToken(HttpResponse<String> response, String ownerId) throws Exception {
        JsonNode body = json.readTree(response.body());
        assertThat(body.path("expiresIn").asInt()).isEqualTo(900);
        SignedJWT jwt = SignedJWT.parse(body.path("accessToken").asText());
        assertThat(jwt.verify(new RSASSAVerifier((RSAPublicKey) SIGNING_KEYS.getPublic()))).isTrue();
        assertThat(jwt.getJWTClaimsSet().getSubject()).isEqualTo(ownerId);
        assertThat(jwt.getJWTClaimsSet().getIssuer()).isEqualTo(ISSUER);
        assertThat(jwt.getJWTClaimsSet().getAudience()).containsExactly("lifeledger-api");
        assertThat(jwt.getJWTClaimsSet().getExpirationTime().toInstant()).isAfter(Instant.now());
        assertThat(jwt.getJWTClaimsSet().getJWTID()).isNotBlank();
        return jwt.getJWTClaimsSet().getJWTID();
    }

    private static Path writePem(String type, byte[] key, String fileName) throws IOException {
        String body = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(key);
        return Files.writeString(keyDirectory.resolve(fileName), "-----BEGIN " + type + "-----\n" + body
                + "\n-----END " + type + "-----\n");
    }

    private static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Cannot generate test signing key", error);
        }
    }
}
