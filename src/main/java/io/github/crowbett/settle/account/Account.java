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

    Money balance() {
        return Money.of(balance, currency);
    }

    /** Applies a signed change; customer accounts reject any change that would overdraw them. */
    void apply(Money delta) {
        Money next = balance().plus(delta);
        if (kind == AccountKind.CUSTOMER && next.isNegative()) {
            throw new InsufficientFundsException(id());
        }
        balance = next.amount();
    }

    AccountView toView() {
        return new AccountView(id(), name, currency, kind, balance, createdAt);
    }
}
