package io.github.crowbett.settle.shared;

import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Resends event publications whose listener failed, for example because the Kafka broker was unreachable. The outbox
 * row stays until delivery succeeds, so an outage delays events but never loses them. Each publication is claimed with
 * a conditional update before it is resent, so instances running this concurrently do not send it twice; consumers
 * still deduplicate, because a send that times out may have reached the broker.
 */
@Component
class FailedEventRedelivery {

    private final FailedEventPublications failed;

    FailedEventRedelivery(FailedEventPublications failed) {
        this.failed = failed;
    }

    @Scheduled(
            fixedDelayString = "${settle.events.redelivery-interval:PT30S}",
            initialDelayString = "${settle.events.redelivery-interval:PT30S}")
    void redeliver() {
        failed.resubmit(ResubmissionOptions.defaults());
    }
}
