package io.github.crowbett.settle.transfer;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A transfer as the API returns it, with the postings that record it. Amounts are in minor units. {@code expiresAt} is
 * set on a pending transfer, and {@code pendingId} on the post, void or expiry that resolves one.
 */
public record TransferView(
        UUID id,
        UUID sourceAccountId,
        UUID destinationAccountId,
        long amount,
        String currency,
        @Nullable String description,
        Instant createdAt,
        List<PostingView> postings,
        TransferType type,
        @Nullable UUID pendingId,
        @Nullable Instant expiresAt) {

    public record PostingView(long id, UUID accountId, long amount) {}
}
