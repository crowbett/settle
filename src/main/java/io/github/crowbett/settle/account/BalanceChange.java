package io.github.crowbett.settle.account;

import io.github.crowbett.settle.shared.Money;
import java.util.UUID;

/** A signed change to one account's balance: negative debits, positive credits. */
public record BalanceChange(UUID accountId, Money delta) {}
