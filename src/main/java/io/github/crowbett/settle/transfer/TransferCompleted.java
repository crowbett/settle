package io.github.crowbett.settle.transfer;

import java.time.Instant;
import java.util.UUID;
import org.springframework.modulith.events.Externalized;

/**
 * Published inside the transaction that moves the money, so Spring Modulith records it in the event publication table
 * (the transactional outbox) if and only if the transfer commits. After commit it is sent to Kafka, keyed by transfer
 * id. Delivery is at least once: consumers deduplicate on {@link #transferId()}.
 */
@Externalized(TransferCompleted.TOPIC + "::#{#this.transferId()}")
public record TransferCompleted(
        UUID transferId,
        String clientId,
        UUID sourceAccountId,
        UUID destinationAccountId,
        long amount,
        String currency,
        Instant completedAt) {

    public static final String TOPIC = "settle.transfers";

    static TransferCompleted of(String clientId, TransferView transfer) {
        return new TransferCompleted(
                transfer.id(),
                clientId,
                transfer.sourceAccountId(),
                transfer.destinationAccountId(),
                transfer.amount(),
                transfer.currency(),
                transfer.createdAt());
    }
}
