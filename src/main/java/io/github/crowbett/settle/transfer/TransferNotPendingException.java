package io.github.crowbett.settle.transfer;

import io.github.crowbett.settle.shared.DomainException;
import io.github.crowbett.settle.shared.ProblemType;
import java.util.UUID;

public final class TransferNotPendingException extends DomainException {

    TransferNotPendingException(UUID id, TransferType type) {
        super(
                ProblemType.TRANSFER_NOT_PENDING,
                "Transfer " + id + " is " + type + ", so it cannot be posted or voided");
    }
}
