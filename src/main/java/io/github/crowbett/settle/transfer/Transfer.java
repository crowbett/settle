package io.github.crowbett.settle.transfer;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.UuidGenerator;
import org.jspecify.annotations.Nullable;

/** An append-only journal entry: one debit and one credit posting that sum to zero. */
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

    @OneToMany(mappedBy = "transfer", cascade = CascadeType.PERSIST)
    @OrderBy("id")
    private List<Posting> postings = new ArrayList<>();

    /** For JPA only. */
    protected Transfer() {}

    Transfer(String clientId, String idempotencyKey, String requestHash, CreateTransfer command, Instant createdAt) {
        this.clientId = clientId;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.sourceAccountId = command.sourceAccountId();
        this.destinationAccountId = command.destinationAccountId();
        this.amount = command.amount();
        this.currency = command.currency();
        this.description = command.description();
        this.createdAt = createdAt;
        postings.add(new Posting(this, sourceAccountId, -amount, currency, createdAt));
        postings.add(new Posting(this, destinationAccountId, amount, currency, createdAt));
    }

    String requestHash() {
        return requestHash;
    }

    TransferView toView() {
        return new TransferView(
                Objects.requireNonNull(id, "transfer not persisted yet"),
                sourceAccountId,
                destinationAccountId,
                amount,
                currency,
                description,
                createdAt,
                postings.stream().map(Posting::toView).toList());
    }
}
