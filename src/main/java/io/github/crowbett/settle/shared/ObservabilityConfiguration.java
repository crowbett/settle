package io.github.crowbett.settle.shared;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;

/**
 * Carries the current trace and MDC into asynchronous work. Spring Boot applies a task decorator bean to the
 * application task executor, which runs Spring Modulith's after-commit event listeners, so the Kafka send for a
 * transfer belongs to the trace of the request that made it.
 */
@Configuration(proxyBeanMethods = false)
class ObservabilityConfiguration {

    @Bean
    ContextPropagatingTaskDecorator contextPropagatingTaskDecorator() {
        return new ContextPropagatingTaskDecorator();
    }
}
