package io.github.crowbett.settle.transfer;

import io.github.crowbett.settle.shared.DomainException;
import io.github.crowbett.settle.shared.ProblemType;
import java.util.UUID;

public final class SameAccountException extends DomainException {

    public SameAccountException(UUID accountId) {
        super(ProblemType.SAME_ACCOUNT, "Cannot transfer from account " + accountId + " to itself");
    }
}
