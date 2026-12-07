package io.github.crowbett.settle.account;

import io.github.crowbett.settle.shared.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Currency;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;
import org.jspecify.annotations.Nullable;

@Entity
@Table(name = "account")
class Account {

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private @Nullable UUID id;

    @Column(name = "owner_id", nullable = false, length = 100, updatable = false)
    private String ownerId;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16, updatable = false)
    private AccountKind kind;

    @Column(nullable = false)
    private long balance;

    /** Money reserved for pending transfers out of this account, not yet posted or released. */
    @Column(name = "pending_debits", nullable = false)
    private long pendingDebits;

    /** Money pending transfers into this account would bring, if posted. */
    @Column(name = "pending_credits", nullable = false)
    private long pendingCredits;

    @Version
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** For JPA only. */
    protected Account() {}

    Account(String ownerId, String name, Currency currency, AccountKind kind, Instant createdAt) {
        if (ownerId.isBlank()) {
            throw new IllegalArgumentException("an account needs an owner");
        }
        this.ownerId = ownerId;
        this.name = name;
        this.currency = currency.getCurrencyCode();
        this.kind = kind;
        this.createdAt = createdAt;
    }

    UUID id() {
        return Objects.requireNonNull(id, "account not persisted yet");
    }

    boolean isOwnedBy(String clientId) {
        return ownerId.equals(clientId);
    }

    /**
     * Applies a signed change without checking limits, so that several changes to one account can be applied before
     * {@link #checkLimits()} judges the result. Throws {@link io.github.crowbett.settle.shared.CurrencyMismatchException}
     * if the change is in another currency.
     */
    void apply(BalanceChange change) {
        balance = money(balance).plus(change.balance()).amount();
        pendingDebits = money(pendingDebits).plus(change.pendingDebits()).amount();
        pendingCredits = money(pendingCredits).plus(change.pendingCredits()).amount();
    }

    /**
     * A customer account can never spend more than its available balance: what it holds minus what pending transfers
     * have reserved. A release of more than was reserved is a bug, not a business error.
     */
    void checkLimits() {
        if (pendingDebits < 0 || pendingCredits < 0) {
            throw new IllegalStateException("Account " + id() + " would release more than its pending transfers hold");
        }
        if (kind == AccountKind.CUSTOMER && available() < 0) {
            throw new InsufficientFundsException(id());
        }
    }

    private long available() {
        return Math.subtractExact(balance, pendingDebits);
    }

    private Money money(long amount) {
        return Money.of(amount, currency);
    }

    AccountView toView() {
        return new AccountView(
                id(), name, currency, kind, balance, createdAt, pendingDebits, pendingCredits, available());
    }
}
