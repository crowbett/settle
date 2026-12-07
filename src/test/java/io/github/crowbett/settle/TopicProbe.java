package io.github.crowbett.settle;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;

/**
 * Reads every partition of a topic from the beginning, outside any consumer group, so a test can assert what was and
 * was not published without disturbing the application's own consumers.
 */
public final class TopicProbe implements AutoCloseable {

    private final KafkaConsumer<String, String> consumer;
    private final List<ConsumerRecord<String, String>> seen = new ArrayList<>();

    public TopicProbe(String bootstrapServers, String topic) {
        consumer = new KafkaConsumer<>(
                Map.of(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers),
                new StringDeserializer(),
                new StringDeserializer());
        List<TopicPartition> partitions = consumer.partitionsFor(topic).stream()
                .map(info -> new TopicPartition(topic, info.partition()))
                .toList();
        consumer.assign(partitions);
        consumer.seekToBeginning(partitions);
    }

    /** Polls until a record with this key has been seen, or the timeout passes. */
    public Optional<ConsumerRecord<String, String>> awaitKey(String key, Duration timeout) {
        Instant deadline = Instant.now().plus(timeout);
        do {
            Optional<ConsumerRecord<String, String>> match = find(key);
            if (match.isPresent()) {
                return match;
            }
            consumer.poll(Duration.ofMillis(200)).forEach(seen::add);
        } while (Instant.now().isBefore(deadline));
        return find(key);
    }

    /** Every record seen so far with this key; call after {@link #awaitKey} has drained the topic far enough. */
    public List<ConsumerRecord<String, String>> recordsWithKey(String key) {
        return seen.stream().filter(r -> key.equals(r.key())).toList();
    }

    private Optional<ConsumerRecord<String, String>> find(String key) {
        return seen.stream().filter(r -> key.equals(r.key())).findFirst();
    }

    @Override
    public void close() {
        consumer.close();
    }
}
