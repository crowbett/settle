package io.github.crowbett.settle.account;

/** Customer accounts can never go below zero; system accounts (funding, fees, settlement) can. */
public enum AccountKind {
    CUSTOMER,
    SYSTEM
}
