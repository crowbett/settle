package io.github.crowbett.settle.audit;

public enum AuditOutcome {
    /** The change was made. */
    SUCCESS,
    /** The caller was not allowed to do it: no valid token, a missing scope, or someone else's resource. */
    DENIED,
    /** The caller was allowed, but the request was invalid or broke a business rule. */
    FAILED
}
