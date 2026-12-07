package io.github.crowbett.settle.shared;

import java.net.URI;
import java.util.Locale;

/** Every domain error the API can return, rendered as an RFC 9457 problem detail. */
public enum ProblemType {
    UNAUTHENTICATED(401, "Authentication required"),
    ACCESS_DENIED(403, "Access denied"),
    ACCOUNT_NOT_FOUND(404, "Account not found"),
    TRANSFER_NOT_FOUND(404, "Transfer not found"),
    INSUFFICIENT_FUNDS(422, "Insufficient funds"),
    CURRENCY_MISMATCH(422, "Currency mismatch"),
    SAME_ACCOUNT(422, "Source and destination are the same account"),
    IDEMPOTENCY_KEY_REUSED(422, "Idempotency key reused with a different request");

    private final int status;
    private final String title;

    ProblemType(int status, String title) {
        this.status = status;
        this.title = title;
    }

    public int status() {
        return status;
    }

    public String title() {
        return title;
    }

    public URI uri() {
        return URI.create("/problems/" + name().toLowerCase(Locale.ROOT).replace('_', '-'));
    }
}
