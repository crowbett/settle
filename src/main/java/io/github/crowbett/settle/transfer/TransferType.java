package io.github.crowbett.settle.transfer;

/**
 * What a transfer does. {@code IMMEDIATE} moves money at once. {@code PENDING} reserves it without moving it, until one
 * resolution referencing it: {@code POST} moves all or part of it and releases the rest, {@code VOID} releases it on
 * request, and {@code EXPIRY} releases it once its timeout has passed.
 */
public enum TransferType {
    IMMEDIATE,
    PENDING,
    POST,
    VOID,
    EXPIRY;

    /** Whether the transfer has postings, so changes balances; the others change only pending totals. */
    boolean movesMoney() {
        return this == IMMEDIATE || this == POST;
    }

    boolean resolvesPending() {
        return this == POST || this == VOID || this == EXPIRY;
    }
}
