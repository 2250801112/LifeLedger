package com.lifeledger.analysis.statistics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(properties = {
        "spring.rabbitmq.listener.simple.auto-startup=false", "spring.rabbitmq.dynamic=false",
        "spring.rabbitmq.username=test", "spring.rabbitmq.password=test", "lifeledger.jwt.issuer=https://issuer.example.test",
        "lifeledger.analysis.publish-delay-ms=3600000"
})
class AnalysisProjectionIT {

    @TempDir
    static Path keyDirectory;

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.13")
            .withDatabaseName("analysis_db");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws Exception {
        var key = new RSAKeyGenerator(2048).generate().toRSAPublicKey();
        String pem = "-----BEGIN PUBLIC KEY-----\n" + Base64.getMimeEncoder(64, new byte[]{'\n'})
                .encodeToString(key.getEncoded()) + "\n-----END PUBLIC KEY-----\n";
        Path file = Files.writeString(keyDirectory.resolve("jwt-public.pem"), pem);
        registry.add("spring.security.oauth2.resourceserver.jwt.public-key-location", () -> file.toUri().toString());
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private RecordEventConsumer consumer;
    @Autowired
    private Budgets budgets;

    @Test
    void replacesTheOldContributionAndRejectsEventsOlderThanTheTombstone() throws Exception {
        change(101, 2, "EXPENSE", "120.00", "2026-11", null, false);
        change(101, 1, "EXPENSE", "100.00", "2026-10", null, false);
        assertAmount("2026-11", "120.00");
        Message refund = change(102, 1, "REFUND", "30.00", "2026-12", "2026-11", false);
        assertAmount("2026-11", "90.00");
        consumer.receive(refund);
        change(102, 1, "REFUND", "30.00", "2026-12", "2026-11", false);
        assertAmount("2026-11", "90.00");
        change(102, 2, "REFUND", "30.00", "2026-12", "2026-11", true);
        assertAmount("2026-11", "120.00");
        change(102, 1, "REFUND", "30.00", "2026-12", "2026-11", false);
        change(101, 3, "EXPENSE", "120.00", "2026-11", null, true);
        assertAmount("2026-11", "0.00");
        assertThat(jdbc.queryForObject("SELECT source_order FROM analysis_ledger WHERE ledger_id = 1",
                Long.class)).isGreaterThanOrEqualTo(10202L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM analysis_month WHERE stat_month IN ('2026-10', '2026-12')",
                Integer.class)).isZero();
    }

    @Test
    void enqueuesBothThresholdsForTotalAndCategoryOnlyOnceWhenSpendCrossesAgain() throws Exception {
        jdbc.update("INSERT INTO analysis_budget (ledger_id, owner_id, stat_month, scope_key, amount_limit) "
                + "VALUES (1, 7, '2026-08', 0, 100), (1, 7, '2026-08', 10, 100), (1, 7, '2026-08', 20, 100)");
        change(201, 1, "INCOME", "140.00", "2026-08", null, false);
        change(202, 1, "TRANSFER", "140.00", "2026-08", null, false);
        change(203, 1, "EXPENSE", "120.00", "2026-08", null, false);
        change(203, 2, "EXPENSE", "60.00", "2026-08", null, false);
        change(203, 3, "EXPENSE", "100.00", "2026-08", null, false);

        assertThat(jdbc.queryForList("SELECT CONCAT(b.scope_key, ':', t.threshold_percent) "
                + "FROM analysis_budget_trigger t JOIN analysis_budget b ON b.id = t.budget_id "
                + "WHERE b.stat_month = '2026-08'", String.class))
                .containsExactlyInAnyOrder("0:80", "0:100", "10:80", "10:100");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM analysis_alert_outbox", Integer.class)).isEqualTo(4);
        assertAmount("2026-08", "100.00");
    }

    @Test
    void waitsForTheHistoricalRefundBeforeEvaluatingANewBudget() throws Exception {
        change(3, 301, 1, "EXPENSE", "200.00", "2026-07", null, false);
        assertThatThrownBy(() -> budgets.create(7, 3, 30201L, "2026-07", 0, new BigDecimal("100.00")))
                .isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(error.getReason()).isEqualTo("PROJECTION_INITIALIZING");
                });
        change(3, 302, 1, "REFUND", "150.00", "2026-08", "2026-07", false);
        var budget = budgets.create(7, 3, 30201L, "2026-07", 0, new BigDecimal("100.00"));
        assertThat(budget.getSpent()).isEqualTo("50.00");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM analysis_budget_trigger WHERE budget_id = ?",
                Integer.class, Long.parseLong(budget.getId()))).isZero();
    }

    private void assertAmount(String month, String amount) {
        assertThat(jdbc.queryForObject("SELECT net_expense FROM analysis_month WHERE ledger_id = 1 AND stat_month = ?",
                BigDecimal.class, month)).isEqualByComparingTo(amount);
    }

    private Message change(long id, long version, String type, String amount, String month, String originalMonth,
                           boolean deleted) throws Exception {
        return change(1, id, version, type, amount, month, originalMonth, deleted);
    }

    private Message change(long ledger, long id, long version, String type, String amount, String month,
                           String originalMonth, boolean deleted) throws Exception {
        var event = json.createObjectNode()
                .put("eventId", UUID.randomUUID().toString())
                .put("eventType", "ledger.transaction.changed").put("eventVersion", 1)
                .put("aggregateId", Long.toString(id)).put("aggregateVersion", version)
                .put("eventTime", "2026-12-01T04:00:00Z");
        var snapshot = event.putObject("snapshot").put("recordId", Long.toString(id))
                .put("ledgerId", Long.toString(ledger)).put("type", type).put("amount", amount)
                .put("categoryId", "10").put("currency", "CNY").put("accountId", "5")
                .putNull("toAccountId").put("occurredAt", month + "-01T04:00:00Z")
                .put("statMonth", month).put("deleted", deleted);
        if (originalMonth != null) {
            snapshot.put("originalRecordId", "101").put("originalStatMonth", originalMonth).put("originalCategoryId", "10");
        }
        Message message = MessageBuilder.withBody(json.writeValueAsBytes(event))
                .setHeader(RecordEventConsumer.ORDER_HEADER, id * 100 + version).build();
        consumer.receive(message);
        return message;
    }
}
