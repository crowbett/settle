package io.github.crowbett.settle.shared;

import java.util.Currency;

/** An amount in the minor units of an ISO 4217 currency: {@code Money.of(1234, "USD")} is $12.34. */
public record Money(long amount, Currency currency) {

    public static Money of(long amount, String currencyCode) {
        return new Money(amount, Currency.getInstance(currencyCode));
    }

    public static Money zero(Currency currency) {
        return new Money(0, currency);
    }

    public Money plus(Money other) {
        if (!currency.equals(other.currency)) {
            throw new CurrencyMismatchException(currency.getCurrencyCode(), other.currency.getCurrencyCode());
        }
        return new Money(Math.addExact(amount, other.amount), currency);
    }

    public Money negate() {
        return new Money(Math.negateExact(amount), currency);
    }

    public boolean isNegative() {
        return amount < 0;
    }
}
