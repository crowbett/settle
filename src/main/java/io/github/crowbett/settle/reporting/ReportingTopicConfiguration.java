package io.github.crowbett.settle.reporting;

import io.github.crowbett.settle.shared.KafkaErrorHandling;
import io.github.crowbett.settle.transfer.TransferCompleted;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** Declares where transfer events this module cannot process are parked for inspection and replay. */
@Configuration(proxyBeanMethods = false)
class ReportingTopicConfiguration {

    @Bean
    NewTopic transferDeadLetterTopic() {
        return TopicBuilder.name(TransferCompleted.TOPIC + KafkaErrorHandling.DEAD_LETTER_SUFFIX)
                .partitions(1)
                .build();
    }
}
