package io.github.crowbett.settle.account;

import io.github.crowbett.settle.shared.DomainException;
import io.github.crowbett.settle.shared.ProblemType;
import java.util.UUID;

public final class AccountNotFoundException extends DomainException {

    public AccountNotFoundException(UUID id) {
        super(ProblemType.ACCOUNT_NOT_FOUND, "No account with id " + id);
    }
}
