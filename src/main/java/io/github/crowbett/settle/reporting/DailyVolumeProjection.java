package io.github.crowbett.settle.reporting;

import io.github.crowbett.settle.transfer.TransferCompleted;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.kafka.support.converter.ConversionException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Counts completed transfers and sums their amounts per UTC day and currency.
 *
 * <p>Each poll is applied in one transaction: one statement claims every event id in {@code processed_event}, and one
 * upsert per day and currency adds up only the events that statement claimed. A redelivered event, even one delivered
 * to two consumers at once during a rebalance, is therefore applied exactly once. Ids and rows are locked in sorted
 * order, so concurrent consumers cannot deadlock. The day comes from the event, not the clock, so a late or replayed
 * event lands on the day the money moved.
 */
@Component
class DailyVolumeProjection {

    static final String CONSUMER = "daily-volume";
    private static final byte[] NO_VALUE = new byte[0];
    private static final Comparator<Bucket> BUCKET_ORDER =
            Comparator.comparing(Bucket::day).thenComparing(Bucket::currency);

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final TransactionOperations transactions;
    private final Clock clock;

    DailyVolumeProjection(JdbcClient jdbc, JsonMapper json, TransactionOperations transactions, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.transactions = transactions;
        this.clock = clock;
    }

    /**
     * Counts a poll's events. An unreadable record stops the batch: the events before it are counted first, because
     * the error handler commits their offsets, and the failure names the record so that it alone goes to the
     * dead-letter topic while the rest are delivered again.
     */
    @KafkaListener(id = CONSUMER, groupId = "settle." + CONSUMER, topics = TransferCompleted.TOPIC, batch = "true")
    void on(List<ConsumerRecord<String, byte @Nullable []>> records) {
        List<TransferCompleted> events = new ArrayList<>(records.size());
        for (int i = 0; i < records.size(); i++) {
            try {
                events.add(read(records.get(i)));
            } catch (ConversionException e) {
                count(events);
                throw new BatchListenerFailedException("Unreadable transfer event", e, i);
            }
        }
        count(events);
    }

    /** Fails with the exception Spring Kafka treats as fatal, so the record is not retried before it is parked. */
    private TransferCompleted read(ConsumerRecord<String, byte @Nullable []> record) {
        try {
            // A missing value reads as empty input and fails like any other unreadable record.
            TransferCompleted event =
                    json.readValue(Objects.requireNonNullElse(record.value(), NO_VALUE), TransferCompleted.class);
            if (event == null) {
                throw new ConversionException(
                        "Unreadable transfer event", record, new IllegalArgumentException("The value is JSON null"));
            }
            return event;
        } catch (JacksonException e) {
            throw new ConversionException("Unreadable transfer event", record, e);
        }
    }

    void count(List<TransferCompleted> events) {
        if (events.isEmpty()) {
            return;
        }
        transactions.executeWithoutResult(status -> {
            Set<UUID> claimed = claim(events);
            Map<Bucket, Totals> totals = new TreeMap<>(BUCKET_ORDER);
            for (TransferCompleted event : events) {
                // remove, so a duplicate within the batch finds its id already counted
                if (claimed.remove(event.transferId())) {
                    Bucket bucket =
                            new Bucket(LocalDate.ofInstant(event.completedAt(), ZoneOffset.UTC), event.currency());
                    totals.merge(bucket, new Totals(1, event.amount()), Totals::plus);
                }
            }
            totals.forEach(this::add);
        });
    }

    /**
     * The ids of these events that no earlier delivery claimed. They are inserted in Postgres's uuid order, so two
     * consumers claiming overlapping batches take the key locks in the same order and one simply waits for the other.
     */
    private Set<UUID> claim(List<TransferCompleted> events) {
        UUID[] ids =
                events.stream().map(TransferCompleted::transferId).distinct().toArray(UUID[]::new);
        return jdbc
                .sql("""
                        insert into processed_event (consumer, event_id, processed_at)
                        select :consumer, id, :now from unnest(:ids) as id order by id
                        on conflict do nothing
                        returning event_id
                        """)
                .param("consumer", CONSUMER)
                .param("ids", ids)
                .param("now", clock.instant().atOffset(ZoneOffset.UTC))
                .query(UUID.class)
                .stream()
                .map(Objects::requireNonNull) // the row mapper never yields null; JdbcClient's signature allows it
                .collect(Collectors.toCollection(HashSet::new));
    }

    private void add(Bucket bucket, Totals totals) {
        jdbc.sql("""
                insert into daily_volume (day, currency, transfer_count, amount)
                values (:day, :currency, :count, :amount)
                on conflict (day, currency) do update
                    set transfer_count = daily_volume.transfer_count + excluded.transfer_count,
                        amount = daily_volume.amount + excluded.amount
                """)
                .param("day", bucket.day())
                .param("currency", bucket.currency())
                .param("count", totals.count())
                .param("amount", totals.amount())
                .update();
    }

    private record Bucket(LocalDate day, String currency) {}

    private record Totals(long count, long amount) {

        Totals plus(Totals other) {
            return new Totals(Math.addExact(count, other.count), Math.addExact(amount, other.amount));
        }
    }
}
