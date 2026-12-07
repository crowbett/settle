package io.github.crowbett.settle.transfer;

import io.github.crowbett.settle.shared.DomainException;
import io.github.crowbett.settle.shared.ProblemType;

public final class IdempotencyKeyReusedException extends DomainException {

    public IdempotencyKeyReusedException(String key) {
        super(
                ProblemType.IDEMPOTENCY_KEY_REUSED,
                "Idempotency key '" + key + "' was already used for a different request");
    }
}
