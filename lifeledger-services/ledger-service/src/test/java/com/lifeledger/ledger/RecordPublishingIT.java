package com.lifeledger.ledger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles("statistics")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RecordPublishingIT {

    private static final String QUEUE = "ledger.transaction.changed";
    private static final String RABBIT_PASSWORD = UUID.randomUUID().toString();

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.13").withDatabaseName("ledger_db");

    @Container
    private static final GenericContainer<?> RABBIT = new GenericContainer<>(
            DockerImageName.parse("rabbitmq:4.1.8-management-alpine"))
            .withEnv("RABBITMQ_DEFAULT_USER", "ledger_it")
            .withEnv("RABBITMQ_DEFAULT_PASS", RABBIT_PASSWORD)
            .withExposedPorts(5672)
            .waitingFor(Wait.forLogMessage(".*Server startup complete.*\\n", 1));

    @TempDir
    static Path keyDirectory;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AmqpAdmin admin;

    @Autowired
    private RabbitTemplate rabbit;

    @Autowired
    private ObjectMapper json;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws IOException, JOSEException {
        byte[] publicKey = new RSAKeyGenerator(2048).generate().toRSAPublicKey().getEncoded();
        Path pem = Files.writeString(keyDirectory.resolve("jwt-public.pem"), "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(publicKey)
                + "\n-----END PUBLIC KEY-----\n");

        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        Flyway.configure().dataSource(source).target("8").load().migrate();
        var fixture = new JdbcTemplate(source);
        fixture.update("INSERT INTO ledger_book (id, owner_id, name, currency, time_zone) "
                + "VALUES (1, 42, 'legacy', 'CNY', 'Asia/Shanghai')");
        fixture.update("INSERT INTO ledger_account (id, ledger_id, name) VALUES (1, 1, 'cash')");
        fixture.update("INSERT INTO ledger_category (id, ledger_id, name, type) VALUES (1, 1, 'food', 'EXPENSE')");
        fixture.update("INSERT INTO ledger_record (id, ledger_id, account_id, category_id, type, amount, "
                + "occurred_at, note, version) VALUES (1, 1, 1, 1, 'EXPENSE', 99.00, '2026-10-02 01:00:00', '', 4)");
        fixture.update("INSERT INTO ledger_record (id, ledger_id, account_id, category_id, original_record_id, "
                + "type, amount, occurred_at, note, version) "
                + "VALUES (2, 1, 1, 1, 1, 'REFUND', 22.00, '2026-10-31 16:00:00', '', 2)");
        fixture.update("INSERT INTO ledger_book (id, owner_id, name, currency, time_zone) "
                + "VALUES (2, 42, 'second', 'CNY', 'Asia/Shanghai')");
        Flyway.configure().dataSource(source).target("10").load().migrate();
        fixture.update("INSERT INTO ledger_record_outbox (event_id, record_id, aggregate_version, payload, "
                        + "available_at, published_at) VALUES (?, 3, 1, ?, "
                        + "DATE_ADD(CURRENT_TIMESTAMP(3), INTERVAL 1 DAY), CURRENT_TIMESTAMP(3))",
                "ac59f68d-b6ba-4bc2-9364-b111f724245e",
                "{\"eventId\":\"ac59f68d-b6ba-4bc2-9364-b111f724245e\",\"aggregateId\":\"3\","
                        + "\"snapshot\":{\"ledgerId\":\"2\"}}");
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", () -> RABBIT.getMappedPort(5672));
        registry.add("spring.rabbitmq.username", () -> "ledger_it");
        registry.add("spring.rabbitmq.password", () -> RABBIT_PASSWORD);
        registry.add("spring.security.oauth2.resourceserver.jwt.public-key-location", () -> pem.toUri().toString());
        registry.add("lifeledger.jwt.issuer", () -> "https://issuer.example.test");
    }

    @Test
    void deferredHeadBlocksLaterEventsOnlyInTheSameLedger() throws Exception {
        // Broker confirms an unroutable message, but the original must remain pending.
        await(() -> eventCount("record_id = 1 AND last_failure = 'unroutable' AND published_at IS NULL") == 1);
        jdbc.update("UPDATE ledger_record_outbox SET available_at = DATE_ADD(CURRENT_TIMESTAMP(3), INTERVAL 1 DAY) "
                + "WHERE record_id = 1");
        admin.declareQueue(new Queue(QUEUE, true));
        jdbc.update("UPDATE ledger_record_outbox SET available_at = CURRENT_TIMESTAMP(3) WHERE record_id IN (2, 3)");
        assertThat(receive().path("aggregateId").asText()).isEqualTo("3");
        assertThat(rabbit.receive(QUEUE, 1600)).isNull();
        assertThat(eventCount("record_id = 2 AND attempts = 0")).isEqualTo(1);

        jdbc.update("UPDATE ledger_record_outbox SET available_at = CURRENT_TIMESTAMP(3) WHERE record_id = 1");
        JsonNode original = receive();
        JsonNode refundEvent = receive();
        assertThat(original.path("aggregateId").asText()).isEqualTo("1");
        assertThat(original.path("aggregateVersion").asInt()).isEqualTo(4);
        assertThat(refundEvent.path("aggregateId").asText()).isEqualTo("2");
        assertThat(refundEvent.path("aggregateVersion").asInt()).isEqualTo(2);
        JsonNode refund = refundEvent.path("snapshot");
        assertThat(refund.path("statMonth").asText()).isEqualTo("2026-11");
        assertThat(refund.path("originalStatMonth").asText()).isEqualTo("2026-10");
        assertThat(refund.path("originalCategoryId").asText()).isEqualTo("1");
        await(() -> eventCount("published_at IS NOT NULL") == 3);
        assertThat(eventCount("record_id = 1 AND attempts > 1")).isEqualTo(1);
        assertThat(eventCount("TRUE")).isEqualTo(3);
    }

    private JsonNode receive() throws IOException {
        var message = rabbit.receive(QUEUE, 15000);
        assertThat(message).isNotNull();
        assertThat(message.getMessageProperties().getReceivedDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(message.getMessageProperties().getContentType()).isEqualTo("application/json");
        JsonNode event = json.readTree(message.getBody());
        assertThat(message.getMessageProperties().getMessageId()).isEqualTo(event.path("eventId").asText());
        Long order = message.getMessageProperties().getHeader("x-lifeledger-record-order");
        assertThat(order).isEqualTo(jdbc.queryForObject("SELECT dispatch_order FROM ledger_record_outbox WHERE event_id = ?",
                Long.class, event.path("eventId").asText()));
        return event;
    }

    private int eventCount(String predicate) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM ledger_record_outbox WHERE " + predicate, Integer.class);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        Instant timeout = Instant.now().plusSeconds(12);
        while (!condition.getAsBoolean() && Instant.now().isBefore(timeout)) {
            Thread.sleep(100);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }
}
