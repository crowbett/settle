package io.github.crowbett.settle.reporting;

import io.github.crowbett.settle.transfer.TransferCompleted;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Counts completed transfers and sums their amounts per UTC day and currency. Idempotent: the event id is claimed in
 * {@code processed_event} in the same transaction as the update, so a redelivered event, even one delivered to two
 * consumers at once during a rebalance, is applied exactly once. The day comes from the event, not the clock, so a
 * late or replayed event lands on the day the money moved.
 */
@Component
class DailyVolumeProjection {

    static final String CONSUMER = "daily-volume";
    private static final Logger log = LoggerFactory.getLogger(DailyVolumeProjection.class);

    private final JdbcClient jdbc;
    private final Clock clock;

    DailyVolumeProjection(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @KafkaListener(id = CONSUMER, groupId = "settle." + CONSUMER, topics = TransferCompleted.TOPIC)
    @Transactional
    void on(TransferCompleted event) {
        if (!claim(event)) {
            log.debug("Skipping transfer {}: already counted", event.transferId());
            return;
        }
        jdbc.sql("""
                insert into daily_volume (day, currency, transfer_count, amount)
                values (:day, :currency, 1, :amount)
                on conflict (day, currency) do update
                    set transfer_count = daily_volume.transfer_count + 1,
                        amount = daily_volume.amount + excluded.amount
                """)
                .param("day", LocalDate.ofInstant(event.completedAt(), ZoneOffset.UTC))
                .param("currency", event.currency())
                .param("amount", event.amount())
                .update();
    }

    /** True for the first delivery of an event. A concurrent duplicate waits on the primary key, then claims nothing. */
    private boolean claim(TransferCompleted event) {
        return jdbc.sql("""
                        insert into processed_event (consumer, event_id, processed_at)
                        values (:consumer, :id, :now)
                        on conflict do nothing
                        """)
                        .param("consumer", CONSUMER)
                        .param("id", event.transferId())
                        .param("now", clock.instant().atOffset(ZoneOffset.UTC))
                        .update()
                == 1;
    }
}
