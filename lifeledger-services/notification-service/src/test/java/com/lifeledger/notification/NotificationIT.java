package com.lifeledger.notification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NotificationIT {

    private static final String ROUTING_KEY = "analysis.budget.threshold.reached";
    private static final String NOTIFICATIONS = "/api/v1/notifications";
    private static final String ISSUER = "https://issuer.example.test";
    private static final RSAKey KEY = generateKey();

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.13")
            .withDatabaseName("notification_db");

    @Container
    private static final GenericContainer<?> RABBIT = new GenericContainer<>("rabbitmq:4.1.8-management-alpine")
            .withEnv("RABBITMQ_DEFAULT_USER", "lifeledger")
            .withEnv("RABBITMQ_DEFAULT_PASS", "integration-test")
            .withExposedPorts(5672);

    @TempDir
    static Path keyDirectory;

    @LocalServerPort
    private int port;
    @Autowired
    private RabbitTemplate rabbit;
    @Autowired
    private ObjectMapper json;

    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws Exception {
        var publicKey = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(KEY.toRSAPublicKey().getEncoded());
        Path pem = Files.writeString(keyDirectory.resolve("jwt-public.pem"),
                "-----BEGIN PUBLIC KEY-----\n" + publicKey + "\n-----END PUBLIC KEY-----\n");
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", () -> RABBIT.getMappedPort(5672));
        registry.add("spring.rabbitmq.username", () -> "lifeledger");
        registry.add("spring.rabbitmq.password", () -> "integration-test");
        registry.add("spring.security.oauth2.resourceserver.jwt.public-key-location", () -> pem.toUri().toString());
        registry.add("lifeledger.jwt.issuer", () -> ISSUER);
    }

    @Test
    void listsTwoThresholdsOnceAndKeepsReadStateForTheOwner() throws Exception {
        String owner = sign("42");
        String other = sign("43");
        assertError(call("GET", NOTIFICATIONS, null), 401, "UNAUTHENTICATED");
        assertError(call("GET", NOTIFICATIONS + "?beforeId=0", owner), 400, "INVALID_REQUEST");
        String trigger = UUID.randomUUID().toString();
        publish(event(trigger, 80));
        publish(event(trigger, 80));
        publish(event(UUID.randomUUID().toString(), 100));

        JsonNode notices = awaitNotices(owner);
        JsonNode newest = notices.get(0);
        String id = newest.path("id").asText();
        assertThat(newest.path("threshold").asInt()).isEqualTo(100);
        assertThat(notices.get(1).path("threshold").asInt()).isEqualTo(80);
        assertThat(newest.path("ledgerId").asText()).isEqualTo("11");
        assertThat(newest.path("budgetId").asText()).isEqualTo("31");
        assertThat(newest.path("month").asText()).isEqualTo("2026-12");
        assertThat(newest.path("categoryId").isNull()).isTrue();
        assertThat(newest.path("spent").asText()).isEqualTo("125.00");
        assertThat(newest.path("limit").asText()).isEqualTo("100.00");
        assertThat(newest.path("createdAt").asText()).isEqualTo("2026-12-04T10:11:12Z");
        assertThat(newest.path("readAt").isNull()).isTrue();
        assertThat(list(NOTIFICATIONS + "?beforeId=" + id, owner)).containsExactly(notices.get(1));
        assertThat(list(NOTIFICATIONS, other)).isEmpty();
        assertError(call("PATCH", NOTIFICATIONS + "/" + id, other), 404, "NOT_FOUND");
        Instant beforeRead = Instant.now().minusSeconds(1);
        assertThat(call("PATCH", NOTIFICATIONS + "/" + id, owner).statusCode()).isEqualTo(204);
        JsonNode readAt = list(NOTIFICATIONS, owner).get(0).path("readAt");
        assertThat(Instant.parse(readAt.asText())).isAfter(beforeRead);
        assertThat(call("PATCH", NOTIFICATIONS + "/" + id, owner).statusCode()).isEqualTo(204);
        assertThat(list(NOTIFICATIONS, owner).get(0).path("readAt")).isEqualTo(readAt);
    }

    @Test
    void movesInvalidPayloadToDeadLetterQueue() {
        publish(event(UUID.randomUUID().toString(), 90));
        Message rejected = rabbit.receive(ROUTING_KEY + ".dead", 12_000);
        assertThat(rejected).isNotNull();
        assertThat(new String(rejected.getBody(), StandardCharsets.UTF_8)).contains("\"threshold\":90");
    }

    @Test
    void deadLetterHandlingKeepsTheMessageBodyOutOfLogs(CapturedOutput output) {
        String payload = "{\"private\":\"budget-fixture\"}";
        publish(payload);
        Message rejected = rabbit.receive(ROUTING_KEY + ".dead", 12_000);
        assertThat(rejected).isNotNull();
        assertThat(new String(rejected.getBody(), StandardCharsets.UTF_8)).isEqualTo(payload);
        assertThat(output.getAll()).doesNotContain("budget-fixture");
    }

    private static String event(String trigger, int threshold) {
        return String.format("{\"eventVersion\":1,\"triggerId\":\"%s\",\"ownerId\":\"42\","
                        + "\"ledgerId\":\"11\",\"budgetId\":\"31\",\"month\":\"2026-12\",\"categoryId\":null,"
                        + "\"threshold\":%d,\"spent\":\"125.00\",\"limit\":\"100.00\","
                        + "\"eventTime\":\"2026-12-04T10:11:12Z\"}", trigger, threshold);
    }

    private void publish(String event) {
        var properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        rabbit.send("", ROUTING_KEY, new Message(event.getBytes(StandardCharsets.UTF_8), properties));
    }

    private JsonNode list(String path, String token) throws IOException, InterruptedException {
        var response = call("GET", path, token);
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }

    private JsonNode awaitNotices(String owner) throws IOException, InterruptedException {
        Instant deadline = Instant.now().plusSeconds(12);
        JsonNode notices = list(NOTIFICATIONS, owner);
        while (notices.size() < 2 && Instant.now().isBefore(deadline)) {
            Thread.sleep(100);
            notices = list(NOTIFICATIONS, owner);
        }
        assertThat(notices).hasSize(2);
        return notices;
    }

    private void assertError(HttpResponse<String> response, int status, String code) throws IOException {
        assertThat(response.statusCode()).isEqualTo(status);
        JsonNode error = json.readTree(response.body());
        assertThat(error.path("code").asText()).isEqualTo(code);
        assertThat(error.path("requestId").asText()).isEqualTo(response.headers().firstValue("X-Request-Id").orElseThrow());
    }

    private HttpResponse<String> call(String method, String path, String token) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(5)).method(method, HttpRequest.BodyPublishers.noBody());
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String sign(String subject) throws Exception {
        Instant now = Instant.now();
        var claims = new JWTClaimsSet.Builder().issuer(ISSUER).audience("lifeledger-api")
                .subject(subject).issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(60))).build();
        var token = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        token.sign(new RSASSASigner(KEY));
        return token.serialize();
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).generate();
        } catch (Exception error) {
            throw new IllegalStateException("Could not generate test key", error);
        }
    }
}
