package io.github.crowbett.settle.account;

import io.github.crowbett.settle.shared.DomainException;
import io.github.crowbett.settle.shared.ProblemType;

public final class AdminScopeRequiredException extends DomainException {

    public AdminScopeRequiredException() {
        super(ProblemType.ACCESS_DENIED, "Opening a SYSTEM account requires the accounts:system or admin scope");
    }
}
