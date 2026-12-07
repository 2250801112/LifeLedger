package com.lifeledger.notification.inbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.DateTimeException;

@Component
@RequiredArgsConstructor
@Slf4j
class BudgetThresholdConsumer {

    static final String THRESHOLD_QUEUE = "analysis.budget.threshold.reached";
    private static final String DEAD_QUEUE = THRESHOLD_QUEUE + ".dead";

    private final ObjectMapper json;
    private final NotificationInbox inbox;

    @RabbitListener(queues = THRESHOLD_QUEUE)
    void consume(Message message) {
        BudgetThresholdEvent event;
        try {
            event = BudgetThresholdEvent.parse(json.readTree(message.getBody()));
        } catch (IOException | IllegalArgumentException | DateTimeException invalid) {
            throw new AmqpRejectAndDontRequeueException("Invalid budget threshold event");
        }
        inbox.receive(event);
    }

    @Configuration(proxyBeanMethods = false)
    static class Queues {

        @Bean
        Queue budgetThresholdQueue() {
            return QueueBuilder.durable(THRESHOLD_QUEUE).deadLetterExchange("")
                    .deadLetterRoutingKey(DEAD_QUEUE).build();
        }

        @Bean
        Queue budgetThresholdDeadQueue() {
            return QueueBuilder.durable(DEAD_QUEUE).build();
        }

        @Bean
        MessageRecoverer budgetThresholdRecoverer() {
            // Spring AMQP's default recoverer prints short message bodies.
            return (message, failure) -> {
                log.warn("Budget threshold event sent to dead letter queue, deliveryTag={} failure={}",
                        message.getMessageProperties().getDeliveryTag(),
                        NestedExceptionUtils.getMostSpecificCause(failure).getClass().getSimpleName());
                throw new AmqpRejectAndDontRequeueException("Budget threshold retries exhausted");
            };
        }
    }
}
