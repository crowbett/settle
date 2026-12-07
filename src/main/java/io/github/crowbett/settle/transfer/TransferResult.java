package io.github.crowbett.settle.transfer;

/** The outcome of a create request: {@code replayed} is true when an earlier request with the same key won. */
public record TransferResult(TransferView transfer, boolean replayed) {}
