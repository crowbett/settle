package io.github.crowbett.settle.audit;

import org.jspecify.annotations.Nullable;

/**
 * One audit record. {@code actor} is the client id, or {@code anonymous} before authentication. {@code resource} is
 * the changed entity ({@code transfer/<id>}) or, for a rejected request, the request path. {@code detail} names the
 * problem type for a rejection.
 */
public record AuditEvent(
        String actor,
        String action,
        String resource,
        AuditOutcome outcome,
        @Nullable String detail) {

    public static final String ANONYMOUS = "anonymous";

    /** The actor for changes settle makes on its own schedule, such as expiring pending transfers. */
    public static final String SYSTEM = "system";

    public static AuditEvent success(String actor, String action, String resource) {
        return new AuditEvent(actor, action, resource, AuditOutcome.SUCCESS, null);
    }
}
