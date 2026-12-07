package io.github.crowbett.settle.shared;

/** A business-rule violation that maps to a {@link ProblemType}. */
public abstract class DomainException extends RuntimeException {

    private final ProblemType type;

    protected DomainException(ProblemType type, String detail) {
        super(detail);
        this.type = type;
    }

    public ProblemType type() {
        return type;
    }
}
