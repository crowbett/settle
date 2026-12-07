package io.github.crowbett.settle.transfer;

import io.github.crowbett.settle.shared.DomainException;
import io.github.crowbett.settle.shared.ProblemType;
import java.time.Instant;
import java.util.UUID;

/** Its timeout has passed: the expiry job releases the money, and nobody can post or void it any more. */
public final class PendingTransferExpiredException extends DomainException {

    PendingTransferExpiredException(UUID pendingId, Instant expiredAt) {
        super(ProblemType.PENDING_TRANSFER_EXPIRED, "Pending transfer " + pendingId + " expired at " + expiredAt);
    }
}
