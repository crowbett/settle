package io.github.crowbett.settle.account;

import io.github.crowbett.settle.shared.Money;
import java.util.UUID;

/**
 * A signed change to one account. {@code balance} moves posted money: negative debits, positive credits. {@code
 * pendingDebits} and {@code pendingCredits} reserve money for a pending transfer (positive) or release it (negative).
 */
public record BalanceChange(UUID accountId, Money balance, Money pendingDebits, Money pendingCredits) {

    public BalanceChange {
        if (!balance.currency().equals(pendingDebits.currency())
                || !balance.currency().equals(pendingCredits.currency())) {
            throw new IllegalArgumentException("a balance change is in a single currency");
        }
    }

    public static BalanceChange posted(UUID accountId, Money delta) {
        Money none = Money.zero(delta.currency());
        return new BalanceChange(accountId, delta, none, none);
    }

    public static BalanceChange pendingDebit(UUID accountId, Money delta) {
        Money none = Money.zero(delta.currency());
        return new BalanceChange(accountId, none, delta, none);
    }

    public static BalanceChange pendingCredit(UUID accountId, Money delta) {
        Money none = Money.zero(delta.currency());
        return new BalanceChange(accountId, none, none, delta);
    }
}
