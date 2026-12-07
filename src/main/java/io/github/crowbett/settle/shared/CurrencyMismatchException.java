package io.github.crowbett.settle.shared;

public final class CurrencyMismatchException extends DomainException {

    public CurrencyMismatchException(String expected, String actual) {
        super(ProblemType.CURRENCY_MISMATCH, "Expected " + expected + " but got " + actual);
    }
}
