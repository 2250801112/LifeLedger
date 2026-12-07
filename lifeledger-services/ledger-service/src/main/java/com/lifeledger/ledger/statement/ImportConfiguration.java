package com.lifeledger.ledger.statement;

import io.minio.MinioClient;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.retry.ImmediateRequeueMessageRecoverer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.amqp.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@Profile("imports")
@EnableScheduling
class ImportConfiguration {

    static final String PARSE_QUEUE = "lifeledger.import.parse";
    static final String DEAD_QUEUE = "lifeledger.import.parse.dead";

    @Bean
    Queue importParseQueue() {
        return QueueBuilder.durable(PARSE_QUEUE).deadLetterExchange("").deadLetterRoutingKey(DEAD_QUEUE).build();
    }

    @Bean
    Queue importDeadQueue() {
        return QueueBuilder.durable(DEAD_QUEUE).build();
    }

    @Bean
    SimpleRabbitListenerContainerFactory importFailureListener(SimpleRabbitListenerContainerFactoryConfigurer configurer,
                                                               ConnectionFactory connectionFactory) {
        var factory = new SimpleRabbitListenerContainerFactory();
        configurer.configure(factory, connectionFactory);
        // This queue retains the terminal-state write until the database accepts it.
        factory.setAdviceChain(RetryInterceptorBuilder.stateless().maxAttempts(3)
                .backOffOptions(1000, 2, 2000).recoverer(new ImmediateRequeueMessageRecoverer()).build());
        return factory;
    }

    @Bean
    MinioClient importMinio(@Value("${lifeledger.imports.endpoint}") String endpoint,
                            @Value("${lifeledger.imports.access-key}") String accessKey,
                            @Value("${lifeledger.imports.secret-key}") String secretKey) {
        MinioClient client = MinioClient.builder().endpoint(endpoint).credentials(accessKey, secretKey).build();
        client.setTimeout(2000, 5000, 5000);
        return client;
    }
}
