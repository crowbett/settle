package io.github.crowbett.settle.shared;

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

    /**
     * True when the problem deliberately hides an access denial, like the 404 for another client's account. The
     * caller sees the same response either way; the audit trail records the denial.
     */
    public boolean concealsDenial() {
        return concealsDenial;
    }
}
