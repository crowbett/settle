package io.github.crowbett.settle.transfer;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.events.Externalized;

/**
 * Money moved: published for an immediate transfer and for the post of a pending one, which then carries the pending
 * transfer's id in {@code pendingId} (null otherwise). A pending transfer, a void and an expiry move no money and do not
 * publish this.
 *
 * <p>Published inside the transaction that moves the money, so Spring Modulith records it in the event publication
 * table (the transactional outbox) if and only if the transfer commits. After commit it is sent to Kafka, keyed by
 * transfer id. Delivery is at least once: consumers deduplicate on {@link #transferId()}.
 */
@Externalized(TransferCompleted.TOPIC + "::#{#this.transferId()}")
public record TransferCompleted(
        UUID transferId,
        String clientId,
        UUID sourceAccountId,
        UUID destinationAccountId,
        long amount,
        String currency,
        Instant completedAt,
        @Nullable UUID pendingId) {

    public static final String TOPIC = "settle.transfers";

    static TransferCompleted of(String clientId, TransferView transfer) {
        return new TransferCompleted(
                transfer.id(),
                clientId,
                transfer.sourceAccountId(),
                transfer.destinationAccountId(),
                transfer.amount(),
                transfer.currency(),
                transfer.createdAt(),
                transfer.pendingId());
    }
}
