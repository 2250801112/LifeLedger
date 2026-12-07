package com.lifeledger.analysis.statistics;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
@RequiredArgsConstructor
public class RecordEventConsumer {

    static final String QUEUE = "ledger.transaction.changed";
    static final String DEAD_QUEUE = QUEUE + ".dead";
    public static final String ORDER_HEADER = "x-lifeledger-record-order";

    private final ObjectMapper json;
    private final RecordProjection projection;

    /** Delivers an event to the transactional projection before the listener acknowledges it. */
    @RabbitListener(queues = QUEUE)
    public void receive(Message message) throws IOException {
        Object dispatchOrder = message.getMessageProperties().getHeader(ORDER_HEADER);
        if (!(dispatchOrder instanceof Long) || (Long) dispatchOrder <= 0) {
            throw new IllegalArgumentException("Invalid record dispatch order");
        }
        projection.apply(RecordEvent.read(json.readTree(message.getBody())), (Long) dispatchOrder);
    }
}
