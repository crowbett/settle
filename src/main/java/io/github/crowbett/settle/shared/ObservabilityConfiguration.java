package io.github.crowbett.settle.shared;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;
import org.springframework.kafka.config.ContainerCustomizer;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;

/**
 * Carries the current trace and MDC into asynchronous work. Spring Boot applies a task decorator bean to the
 * application task executor, which runs Spring Modulith's after-commit event listeners, so the Kafka send for a
 * transfer belongs to the trace of the request that made it. Batch listeners record one consumer span per record, each
 * continuing the trace its record headers carry, instead of one span for the whole poll that continues only the first
 * record's trace.
 */
@Configuration(proxyBeanMethods = false)
class ObservabilityConfiguration {

    @Bean
    ContextPropagatingTaskDecorator contextPropagatingTaskDecorator() {
        return new ContextPropagatingTaskDecorator();
    }

    @Bean
    ContainerCustomizer<Object, Object, ConcurrentMessageListenerContainer<Object, Object>>
            recordObservationsInBatch() {
        return container -> container.getContainerProperties().setRecordObservationsInBatch(true);
    }
}
