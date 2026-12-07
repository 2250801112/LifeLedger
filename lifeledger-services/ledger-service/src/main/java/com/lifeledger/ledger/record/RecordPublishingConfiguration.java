package com.lifeledger.ledger.record;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@Profile("statistics")
@EnableScheduling
class RecordPublishingConfiguration {
}
