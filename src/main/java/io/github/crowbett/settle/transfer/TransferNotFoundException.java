package io.github.crowbett.settle.transfer;

import io.github.crowbett.settle.shared.DomainException;
import io.github.crowbett.settle.shared.ProblemType;
import java.util.UUID;

public final class TransferNotFoundException extends DomainException {

    public TransferNotFoundException(UUID id) {
        super(ProblemType.TRANSFER_NOT_FOUND, "No transfer with id " + id);
    }
}
