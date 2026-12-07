package io.github.crowbett.settle.account;

import java.time.Instant;
import java.util.UUID;

/**
 * An account as the API returns it, in minor units of {@code currency}. {@code balance} is the posted money; {@code
 * pendingDebits} and {@code pendingCredits} are held by pending transfers out of and into the account, and {@code
 * availableBalance} is what can still be spent: the balance minus the pending debits.
 */
public record AccountView(
        UUID id,
        String name,
        String currency,
        AccountKind kind,
        long balance,
        Instant createdAt,
        long pendingDebits,
        long pendingCredits,
        long availableBalance) {}
