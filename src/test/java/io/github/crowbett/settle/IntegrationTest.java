package io.github.crowbett.settle;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/** One shared application context and Postgres container for every integration test. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
        properties = {
            "settle.security.clients.seeded-client.secret=seeded-secret",
            "settle.security.clients.seeded-client.scopes=accounts:read",
            // Fail fast and retry often, so the broker outage test runs in seconds.
            "spring.kafka.producer.properties.delivery.timeout.ms=4000",
            "spring.kafka.producer.properties.request.timeout.ms=2000",
            "spring.kafka.producer.properties.max.block.ms=4000",
            "settle.events.redelivery-interval=PT2S",
            // Tests run the expiry job themselves, at the time they choose.
            "settle.pending-transfers.expiry-interval=PT24H",
            "management.opentelemetry.tracing.export.schedule-delay=100ms"
        })
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, ApiClients.class, InMemoryTracing.class})
public @interface IntegrationTest {}
