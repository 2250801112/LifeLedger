package com.lifeledger.analysis.statistics;

import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@RequiredArgsConstructor
@Slf4j
class AlertPublisher {

    static final String DESTINATION = "analysis.budget.threshold.reached";

    private final JdbcTemplate jdbc;
    private final RabbitTemplate rabbit;

    @Scheduled(fixedDelayString = "${lifeledger.analysis.publish-delay-ms:500}")
    public void publish() {
        var due = jdbc.query("SELECT trigger_id, payload, attempts FROM analysis_alert_outbox "
                        + "WHERE available_at <= CURRENT_TIMESTAMP(3) ORDER BY available_at, trigger_id LIMIT 10",
                (row, index) -> new Pending(row.getString(1), row.getString(2), row.getLong(3)));
        for (Pending alert : due) {
            long attempt = alert.attempts + 1;
            int claimed = jdbc.update("UPDATE analysis_alert_outbox SET available_at = "
                            + "TIMESTAMPADD(SECOND, 15, CURRENT_TIMESTAMP(3)), attempts = ? "
                            + "WHERE trigger_id = ? AND attempts = ? AND available_at <= CURRENT_TIMESTAMP(3)",
                    attempt, alert.id, alert.attempts);
            if (claimed == 0) {
                continue;
            }
            try {
                CorrelationData correlation = new CorrelationData();
                rabbit.send("", DESTINATION, MessageBuilder.withBody(alert.payload.getBytes(StandardCharsets.UTF_8))
                        .setContentType("application/json").setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                        .setMessageId(alert.id).build(), correlation);
                if (correlation.getFuture().get(3, TimeUnit.SECONDS).isAck() && correlation.getReturned() == null) {
                    jdbc.update("DELETE FROM analysis_alert_outbox WHERE trigger_id = ? AND attempts = ?",
                            alert.id, attempt);
                    continue;
                }
                retry(alert.id, attempt, "rejected_or_unroutable");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (AmqpException | ExecutionException | TimeoutException error) {
                retry(alert.id, attempt, error.getClass().getSimpleName());
                return;
            }
        }
    }

    private void retry(String alertId, long attempt, String reason) {
        int delay = 1 << (int) Math.min(attempt, 6);
        jdbc.update("UPDATE analysis_alert_outbox SET available_at = TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP(3)) "
                + "WHERE trigger_id = ? AND attempts = ?", delay, alertId, attempt);
        log.warn("Budget alert publish pending triggerId={} attempt={} reason={}", alertId, attempt, reason);
    }

    @AllArgsConstructor
    private static final class Pending {
        final String id;
        final String payload;
        final long attempts;
    }
}
