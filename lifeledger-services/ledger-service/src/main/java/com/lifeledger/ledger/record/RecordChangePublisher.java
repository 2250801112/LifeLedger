package com.lifeledger.ledger.record;

import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@Profile("statistics")
@RequiredArgsConstructor
class RecordChangePublisher {

    private static final Logger LOG = LoggerFactory.getLogger(RecordChangePublisher.class);
    private static final int MAX_PER_SWEEP = 100;

    private final JdbcTemplate jdbc;
    private final RabbitTemplate rabbit;

    @Scheduled(fixedDelay = 500)
    public void publish() {
        int remaining = MAX_PER_SWEEP;
        while (remaining > 0) {
            var records = jdbc.query("SELECT o.event_id, o.payload, o.attempts, o.dispatch_order FROM ledger_record_outbox o "
                            + "WHERE o.published_at IS NULL AND o.available_at <= CURRENT_TIMESTAMP(3) "
                            + "AND NOT EXISTS (SELECT 1 FROM ledger_record_outbox older WHERE older.ledger_id = o.ledger_id "
                            + "AND older.published_at IS NULL AND older.dispatch_order < o.dispatch_order) "
                            + "ORDER BY o.available_at, o.dispatch_order LIMIT ?",
                    (row, index) -> new PendingEvent(row.getString(1), row.getString(2), row.getLong(3), row.getLong(4)),
                    Math.min(10, remaining));
            if (records.isEmpty()) {
                return;
            }
            remaining -= records.size();
            for (PendingEvent event : records) {
                // Same-ledger inserts hold the ledger lock when assigning order, so an earlier head cannot appear.
                int claimed = jdbc.update("UPDATE ledger_record_outbox SET attempts = attempts + 1, available_at = "
                                + "TIMESTAMPADD(SECOND, 15, CURRENT_TIMESTAMP(3)) "
                                + "WHERE event_id = ? AND attempts = ? AND published_at IS NULL "
                                + "AND available_at <= CURRENT_TIMESTAMP(3)", event.id, event.previousAttempts);
                if (claimed == 1 && !publishClaimed(event)) {
                    return;
                }
            }
        }
    }

    private boolean publishClaimed(PendingEvent event) {
        long attempt = event.previousAttempts + 1;
        var correlation = new CorrelationData(event.id + ":" + attempt);
        var message = MessageBuilder.withBody(event.payload.getBytes(StandardCharsets.UTF_8))
                .setMessageId(event.id)
                .setHeader("x-lifeledger-record-order", event.order)
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding(StandardCharsets.UTF_8.name())
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .build();
        try {
            rabbit.send("", RecordChangeOutbox.EVENT_TYPE, message, correlation);
            var confirm = correlation.getFuture().get(3, TimeUnit.SECONDS);
            if (confirm.isAck() && correlation.getReturned() == null) {
                jdbc.update("UPDATE ledger_record_outbox SET published_at = CURRENT_TIMESTAMP(3), last_failure = NULL "
                        + "WHERE event_id = ? AND attempts = ? AND published_at IS NULL", event.id, attempt);
            } else {
                defer(event.id, attempt, confirm.isAck() ? "unroutable" : "nack");
            }
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (AmqpException | TimeoutException | ExecutionException failure) {
            defer(event.id, attempt, failure.getClass().getSimpleName());
            return false;
        }
    }

    private void defer(String eventId, long attempt, String reason) {
        long delay = 5 * Math.min(attempt, 12);
        jdbc.update("UPDATE ledger_record_outbox SET available_at = TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP(3)), "
                + "last_failure = ? WHERE event_id = ? AND attempts = ? AND published_at IS NULL",
                delay, reason, eventId, attempt);
        LOG.warn("Transaction publish deferred eventId={} attempt={} reason={}", eventId, attempt, reason);
    }

    @AllArgsConstructor
    private static final class PendingEvent {
        final String id;
        final String payload;
        final long previousAttempts;
        final long order;
    }
}
