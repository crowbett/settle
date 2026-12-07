package io.github.crowbett.settle.transfer;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.UuidGenerator;
import org.jspecify.annotations.Nullable;

/**
 * An append-only journal entry. One that moves money has a debit and a credit posting that sum to zero; a pending
 * transfer and the void or expiry that releases it have none, and change only the accounts' pending totals.
 */
@Entity
@Immutable
@Table(name = "transfer")
class Transfer {

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private @Nullable UUID id;

    @Column(name = "client_id", nullable = false, length = 100)
    private String clientId;

    @Column(name = "idempotency_key", nullable = false, length = 255)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private TransferType type;

    @Column(name = "source_account_id", nullable = false)
    private UUID sourceAccountId;

    @Column(name = "destination_account_id", nullable = false)
    private UUID destinationAccountId;

    @Column(nullable = false)
    private long amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(length = 255)
    private @Nullable String description;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** For a pending transfer, when it expires; null otherwise. */
    @Column(name = "expires_at")
    private @Nullable Instant expiresAt;

    /** For a post, void or expiry, the pending transfer it resolves; null otherwise. */
    @Column(name = "pending_id")
    private @Nullable UUID pendingId;

    @OneToMany(mappedBy = "transfer", cascade = CascadeType.PERSIST)
    @OrderBy("id")
    private List<Posting> postings = new ArrayList<>();

    /** For JPA only. */
    protected Transfer() {}

    private Transfer(
            TransferType type,
            String clientId,
            String idempotencyKey,
            String requestHash,
            UUID sourceAccountId,
            UUID destinationAccountId,
            long amount,
            String currency,
            @Nullable String description,
            Instant createdAt) {
        this.type = type;
        this.clientId = clientId;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.sourceAccountId = sourceAccountId;
        this.destinationAccountId = destinationAccountId;
        this.amount = amount;
        this.currency = currency;
        this.description = description;
        // Postgres keeps microseconds. Truncating here keeps what is stored equal to what this instance and its
        // response carry, and makes "now >= expires_at" come out the same in Java and in the database's triggers.
        this.createdAt = createdAt.truncatedTo(ChronoUnit.MICROS);
        if (type.movesMoney()) {
            postings.add(new Posting(this, sourceAccountId, -amount, currency, this.createdAt));
            postings.add(new Posting(this, destinationAccountId, amount, currency, this.createdAt));
        }
    }

    /** An immediate transfer, or a pending one expiring {@code command.timeout()} after {@code createdAt}. */
    static Transfer create(
            String clientId, String idempotencyKey, String requestHash, CreateTransfer command, Instant createdAt) {
        Transfer transfer = new Transfer(
                command.timeout() == null ? TransferType.IMMEDIATE : TransferType.PENDING,
                clientId,
                idempotencyKey,
                requestHash,
                command.sourceAccountId(),
                command.destinationAccountId(),
                command.amount(),
                command.currency(),
                command.description(),
                createdAt);
        if (command.timeout() != null) {
            transfer.expiresAt = transfer.createdAt.plus(command.timeout()).truncatedTo(ChronoUnit.MICROS);
        }
        return transfer;
    }

    /**
     * A post, void or expiry of this pending transfer, between the same accounts, by the client that created it. A post
     * moves {@code amount}; a void or expiry records the whole amount it releases.
     */
    Transfer resolve(TransferType resolution, long amount, String idempotencyKey, String requestHash, Instant at) {
        if (type != TransferType.PENDING || !resolution.resolvesPending()) {
            throw new IllegalStateException("only a post, void or expiry resolves a pending transfer");
        }
        Transfer transfer = new Transfer(
                resolution,
                clientId,
                idempotencyKey,
                requestHash,
                sourceAccountId,
                destinationAccountId,
                amount,
                currency,
                null,
                at);
        transfer.pendingId = id();
        return transfer;
    }

    UUID id() {
        return Objects.requireNonNull(id, "transfer not persisted yet");
    }

    TransferType type() {
        return type;
    }

    String clientId() {
        return clientId;
    }

    UUID sourceAccountId() {
        return sourceAccountId;
    }

    UUID destinationAccountId() {
        return destinationAccountId;
    }

    long amount() {
        return amount;
    }

    String currency() {
        return currency;
    }

    /** When this pending transfer expires; throws for any other type. */
    Instant expiresAt() {
        return Objects.requireNonNull(expiresAt, "only a pending transfer expires");
    }

    String requestHash() {
        return requestHash;
    }

    TransferView toView() {
        return new TransferView(
                id(),
                sourceAccountId,
                destinationAccountId,
                amount,
                currency,
                description,
                createdAt,
                postings.stream().map(Posting::toView).toList(),
                type,
                pendingId,
                expiresAt);
    }
}
