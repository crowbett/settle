package io.github.crowbett.settle.account;

import java.time.Instant;
import java.util.UUID;

/** An account as the API returns it. {@code balance} is in minor units of {@code currency}. */
public record AccountView(UUID id, String name, String currency, AccountKind kind, long balance, Instant createdAt) {}
