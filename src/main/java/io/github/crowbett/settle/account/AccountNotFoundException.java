package io.github.crowbett.settle.account;

import io.github.crowbett.settle.shared.DomainException;
import io.github.crowbett.settle.shared.ProblemType;
import java.util.UUID;

public final class AccountNotFoundException extends DomainException {

    public AccountNotFoundException(UUID id) {
        this(id, false);
    }

    private AccountNotFoundException(UUID id, boolean concealsDenial) {
        super(ProblemType.ACCOUNT_NOT_FOUND, "No account with id " + id, concealsDenial);
    }

    /** The account exists but belongs to another client; reported exactly like a missing one. */
    static AccountNotFoundException concealingDenial(UUID id) {
        return new AccountNotFoundException(id, true);
    }
}
