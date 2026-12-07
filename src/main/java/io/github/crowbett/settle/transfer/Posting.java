package io.github.crowbett.settle.transfer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/** One signed line of a transfer against one account: negative is a debit, positive a credit. */
@Entity
@Immutable
@Table(name = "posting")
class Posting {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "posting_seq")
    @SequenceGenerator(name = "posting_seq", sequenceName = "posting_seq", allocationSize = 50)
    private @Nullable Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transfer_id", nullable = false)
    @SuppressWarnings("UnusedVariable") // written by Hibernate as the transfer_id foreign key, never read in Java
    private Transfer transfer;

    @Column(name = "account_id", nullable = false)
    private UUID accountId;

    @Column(nullable = false)
    private long amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** For JPA only. */
    protected Posting() {}

    Posting(Transfer transfer, UUID accountId, long amount, String currency, Instant createdAt) {
        this.transfer = transfer;
        this.accountId = accountId;
        this.amount = amount;
        this.currency = currency;
        this.createdAt = createdAt;
    }

    TransferView.PostingView toView() {
        return new TransferView.PostingView(Objects.requireNonNull(id, "posting not persisted yet"), accountId, amount);
    }
}
