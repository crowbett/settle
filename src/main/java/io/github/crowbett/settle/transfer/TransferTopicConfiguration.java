package io.github.crowbett.settle.transfer;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Declares the transfer and pending-transfer topics so they exist before the first event, with enough partitions to
 * spread consumers. The replication factor is left to the broker's default, which a production cluster sets.
 */
@Configuration(proxyBeanMethods = false)
class TransferTopicConfiguration {

    @Bean
    NewTopic transferTopic(@Value("${settle.transfers.topic-partitions:6}") int partitions) {
        return TopicBuilder.name(TransferCompleted.TOPIC).partitions(partitions).build();
    }

    @Bean
    NewTopic pendingTransferTopic(@Value("${settle.transfers.topic-partitions:6}") int partitions) {
        return TopicBuilder.name(PendingTransferEvent.TOPIC)
                .partitions(partitions)
                .build();
    }
}
