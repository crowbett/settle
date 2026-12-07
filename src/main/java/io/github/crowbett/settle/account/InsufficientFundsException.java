package io.github.crowbett.settle.account;

import io.github.crowbett.settle.shared.DomainException;
import io.github.crowbett.settle.shared.ProblemType;
import java.util.UUID;

public final class InsufficientFundsException extends DomainException {

    public InsufficientFundsException(UUID accountId) {
        super(ProblemType.INSUFFICIENT_FUNDS, "Account " + accountId + " has insufficient funds");
    }
}
