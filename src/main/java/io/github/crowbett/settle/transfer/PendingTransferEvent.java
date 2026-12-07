package io.github.crowbett.settle.transfer;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.modulith.events.Externalized;

/**
 * The life of a pending transfer, on its own topic so that consumers of {@link TransferCompleted} see no new shapes.
 * Every event is keyed by {@link #pendingId()}, so one pending transfer's events share a partition and arrive in order:
 * {@code CREATED}, then one of {@code POSTED}, {@code VOIDED} or {@code EXPIRED}. The JSON names its kind in {@code
 * type}. Published through the transactional outbox like {@link TransferCompleted}; delivery is at least once, and
 * {@link #transferId()} (the pending transfer for {@code CREATED}, the resolution otherwise) identifies each event.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = PendingTransferEvent.Created.class, name = "CREATED"),
    @JsonSubTypes.Type(value = PendingTransferEvent.Posted.class, name = "POSTED"),
    @JsonSubTypes.Type(value = PendingTransferEvent.Voided.class, name = "VOIDED"),
    @JsonSubTypes.Type(value = PendingTransferEvent.Expired.class, name = "EXPIRED")
})
public sealed interface PendingTransferEvent {

    String TOPIC = "settle.pending-transfers";

    UUID pendingId();

    UUID transferId();

    String clientId();

    /** The amount was reserved, until {@code expiresAt} at the latest. */
    @Externalized(TOPIC + "::#{#this.pendingId()}")
    record Created(
            UUID pendingId,
            String clientId,
            UUID sourceAccountId,
            UUID destinationAccountId,
            long amount,
            String currency,
            Instant createdAt,
            Instant expiresAt)
            implements PendingTransferEvent {

        @Override
        public UUID transferId() {
            return pendingId;
        }
    }

    /** {@code amount} of the {@code pendingAmount} moved, by transfer {@code transferId}; the rest was released. */
    @Externalized(TOPIC + "::#{#this.pendingId()}")
    record Posted(
            UUID pendingId,
            UUID transferId,
            String clientId,
            UUID sourceAccountId,
            UUID destinationAccountId,
            long amount,
            long pendingAmount,
            String currency,
            Instant postedAt)
            implements PendingTransferEvent {}

    /** The client voided it: all {@code amount} was released and nothing moved. */
    @Externalized(TOPIC + "::#{#this.pendingId()}")
    record Voided(
            UUID pendingId,
            UUID transferId,
            String clientId,
            UUID sourceAccountId,
            UUID destinationAccountId,
            long amount,
            String currency,
            Instant voidedAt)
            implements PendingTransferEvent {}

    /** Its timeout passed unresolved: all {@code amount} was released and nothing moved. */
    @Externalized(TOPIC + "::#{#this.pendingId()}")
    record Expired(
            UUID pendingId,
            UUID transferId,
            String clientId,
            UUID sourceAccountId,
            UUID destinationAccountId,
            long amount,
            String currency,
            Instant expiredAt)
            implements PendingTransferEvent {}

    /** The event recording {@code transfer}: a pending transfer, or the post, void or expiry of {@code pending}. */
    static PendingTransferEvent of(TransferView transfer, String clientId, long pendingAmount) {
        UUID pendingId = transfer.pendingId();
        return switch (transfer.type()) {
            case PENDING ->
                new Created(
                        transfer.id(),
                        clientId,
                        transfer.sourceAccountId(),
                        transfer.destinationAccountId(),
                        transfer.amount(),
                        transfer.currency(),
                        transfer.createdAt(),
                        Objects.requireNonNull(transfer.expiresAt()));
            case POST ->
                new Posted(
                        Objects.requireNonNull(pendingId),
                        transfer.id(),
                        clientId,
                        transfer.sourceAccountId(),
                        transfer.destinationAccountId(),
                        transfer.amount(),
                        pendingAmount,
                        transfer.currency(),
                        transfer.createdAt());
            case VOID ->
                new Voided(
                        Objects.requireNonNull(pendingId),
                        transfer.id(),
                        clientId,
                        transfer.sourceAccountId(),
                        transfer.destinationAccountId(),
                        transfer.amount(),
                        transfer.currency(),
                        transfer.createdAt());
            case EXPIRY ->
                new Expired(
                        Objects.requireNonNull(pendingId),
                        transfer.id(),
                        clientId,
                        transfer.sourceAccountId(),
                        transfer.destinationAccountId(),
                        transfer.amount(),
                        transfer.currency(),
                        transfer.createdAt());
            case IMMEDIATE -> throw new IllegalArgumentException("an immediate transfer has no pending life");
        };
    }
}
