package com.lifeledger.analysis.statistics;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Slf4j
class AnalysisMessaging {

    @Bean
    Queue transactionEvents() {
        return QueueBuilder.durable(RecordEventConsumer.QUEUE)
                .withArgument("x-single-active-consumer", true)
                .deadLetterExchange("").deadLetterRoutingKey(RecordEventConsumer.DEAD_QUEUE).build();
    }

    @Bean
    Queue deadTransactionEvents() {
        return QueueBuilder.durable(RecordEventConsumer.DEAD_QUEUE).build();
    }

    @Bean
    MessageRecoverer deadLetterRecordEvent() {
        return (message, error) -> {
            log.warn("Transaction event dead-lettered messageId={} error={}",
                    message.getMessageProperties().getMessageId(),
                    NestedExceptionUtils.getMostSpecificCause(error).getClass().getSimpleName());
            throw new AmqpRejectAndDontRequeueException("Transaction event processing failed");
        };
    }
}
