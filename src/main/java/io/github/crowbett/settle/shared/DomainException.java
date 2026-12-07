package io.github.crowbett.settle.shared;

import java.util.Map;

/** A business-rule violation that maps to a {@link ProblemType}. */
public abstract class DomainException extends RuntimeException {

    private final ProblemType type;
    private final boolean concealsDenial;

    protected DomainException(ProblemType type, String detail) {
        this(type, detail, false);
    }

    protected DomainException(ProblemType type, String detail, boolean concealsDenial) {
        super(detail);
        this.type = type;
        this.concealsDenial = concealsDenial;
    }

    public ProblemType type() {
        return type;
    }

    /** Extension members of the problem, for clients that act on the outcome rather than parse its detail. */
    public Map<String, Object> properties() {
        return Map.of();
    }

    /**
     * True when the problem deliberately hides an access denial, like the 404 for another client's account. The
     * caller sees the same response either way; the audit trail records the denial.
     */
    public boolean concealsDenial() {
        return concealsDenial;
    }
}
