package io.github.crowbett.settle.transfer;

import java.time.Instant;
import java.util.UUID;

/** One posting on an account's statement. {@code postingId} doubles as the pagination cursor. */
public record StatementLine(long postingId, UUID transferId, long amount, String currency, Instant createdAt) {}
