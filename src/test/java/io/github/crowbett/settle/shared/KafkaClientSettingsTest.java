package io.github.crowbett.settle.shared;

import java.io.IOException;
import java.time.Duration;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.kafka.autoconfigure.KafkaConfigBuilder;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.core.io.ClassPathResource;

/**
 * The Kafka clients validate their settings only when constructed, and the integration tests override the timeouts,
 * so this builds a producer and a consumer from the shipped application.yaml to prove production would start.
 */
class KafkaClientSettingsTest {

    @Test
    void theKafkaClientsAcceptTheShippedSettings() throws IOException {
        var defaultDocument = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yaml"))
                .getFirst();
        KafkaProperties kafka = new Binder(ConfigurationPropertySources.from(defaultDocument))
                .bind("spring.kafka", KafkaProperties.class)
                .orElseGet(KafkaProperties::new);
        KafkaConfigBuilder config = KafkaConfigBuilder.of(kafka);

        new KafkaProducer<>(config.producer().build(), new ByteArraySerializer(), new ByteArraySerializer())
                .close(Duration.ZERO);
        new KafkaConsumer<>(config.consumer().build(), new ByteArrayDeserializer(), new ByteArrayDeserializer())
                .close();
    }
}
