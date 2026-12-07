package io.github.crowbett.settle.transfer;

import io.github.crowbett.settle.shared.DomainException;
import io.github.crowbett.settle.shared.ProblemType;
import java.util.UUID;

public final class TransferNotFoundException extends DomainException {

    public TransferNotFoundException(UUID id) {
        this(id, false);
    }

    private TransferNotFoundException(UUID id, boolean concealsDenial) {
        super(ProblemType.TRANSFER_NOT_FOUND, "No transfer with id " + id, concealsDenial);
    }

    /** The transfer exists but involves none of the caller's accounts; reported exactly like a missing one. */
    static TransferNotFoundException concealingDenial(UUID id) {
        return new TransferNotFoundException(id, true);
    }
}
