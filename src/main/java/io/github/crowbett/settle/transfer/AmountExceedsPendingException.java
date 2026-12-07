package io.github.crowbett.settle.transfer;

import io.github.crowbett.settle.shared.DomainException;
import io.github.crowbett.settle.shared.ProblemType;
import java.util.UUID;

public final class AmountExceedsPendingException extends DomainException {

    AmountExceedsPendingException(UUID pendingId, long requested, long pending) {
        super(
                ProblemType.AMOUNT_EXCEEDS_PENDING,
                "Cannot post " + requested + " of pending transfer " + pendingId + ", which holds " + pending);
    }
}
