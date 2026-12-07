package com.lifeledger.ledger.statement;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@Profile("imports")
@RequiredArgsConstructor
class ImportPublisher {

    private static final Logger LOG = LoggerFactory.getLogger(ImportPublisher.class);
    private final JdbcTemplate jdbc;
    private final RabbitTemplate rabbit;

    @Scheduled(fixedDelay = 500)
    public void publish() {
        List<Long> pending = jdbc.queryForList("SELECT task_id FROM ledger_import_outbox "
                + "WHERE available_at <= CURRENT_TIMESTAMP(3) ORDER BY available_at, task_id LIMIT 10", Long.class);
        for (long id : pending) {
            // A crash after claiming delays delivery briefly. A crash after publishing may deliver twice.
            int claimed = jdbc.update("UPDATE ledger_import_outbox SET available_at = "
                    + "TIMESTAMPADD(SECOND, 15, CURRENT_TIMESTAMP(3)), attempts = attempts + 1 "
                    + "WHERE task_id = ? AND available_at <= CURRENT_TIMESTAMP(3)", id);
            if (claimed == 0) {
                continue;
            }
            try {
                CorrelationData correlation = new CorrelationData();
                rabbit.convertAndSend("", ImportConfiguration.PARSE_QUEUE, Long.toString(id), correlation);
                if (correlation.getFuture().get(3, TimeUnit.SECONDS).isAck() && correlation.getReturned() == null) {
                    jdbc.update("DELETE FROM ledger_import_outbox WHERE task_id = ?", id);
                } else {
                    LOG.warn("Import parse message was rejected or unroutable taskId={}", id);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (AmqpException | TimeoutException | ExecutionException failure) {
                LOG.warn("Import parse message remains queued for publish taskId={} error={}",
                        id, failure.getClass().getSimpleName());
                return;
            }
        }
    }
}
