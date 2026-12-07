package io.github.crowbett.settle.shared;

import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

/**
 * How every Kafka listener handles a record it cannot process. Transient failures, such as the database being briefly
 * unavailable, are retried with exponential backoff; a record that still fails, or can never succeed because it cannot
 * be read, is published to {@code <topic>-dlt} instead of being dropped, and the listener moves on.
 */
@Configuration(proxyBeanMethods = false)
public class KafkaErrorHandling {

    public static final String DEAD_LETTER_SUFFIX = "-dlt";

    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaOperations<?, ?> kafka) {
        // A negative partition lets Kafka choose, so the dead-letter topic need not mirror the source's partitions.
        var deadLetters = new DeadLetterPublishingRecoverer(
                kafka, (record, failure) -> new TopicPartition(record.topic() + DEAD_LETTER_SUFFIX, -1));
        var backOff = new ExponentialBackOffWithMaxRetries(5);
        backOff.setInitialInterval(500);
        backOff.setMultiplier(2);
        backOff.setMaxInterval(5_000);
        return new DefaultErrorHandler(deadLetters, backOff);
    }
}
