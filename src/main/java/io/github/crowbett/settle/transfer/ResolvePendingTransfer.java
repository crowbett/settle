package io.github.crowbett.settle.transfer;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A request to resolve a pending transfer: {@code POST} moves {@code amount} (the whole pending amount when null) and
 * releases the rest; {@code VOID} releases all of it.
 */
record ResolvePendingTransfer(
        UUID pendingId, TransferType type, @Nullable Long amount) {

    ResolvePendingTransfer {
        if (type != TransferType.POST && type != TransferType.VOID) {
            throw new IllegalArgumentException("a client resolves a pending transfer by posting or voiding it");
        }
        if (amount != null && (type != TransferType.POST || amount <= 0)) {
            throw new IllegalArgumentException("only a post takes an amount, and it must be positive");
        }
    }

    static ResolvePendingTransfer post(UUID pendingId, @Nullable Long amount) {
        return new ResolvePendingTransfer(pendingId, TransferType.POST, amount);
    }

    static ResolvePendingTransfer voiding(UUID pendingId) {
        return new ResolvePendingTransfer(pendingId, TransferType.VOID, null);
    }

    /**
     * Hashed like {@link CreateTransfer#fingerprint()}, but starting with the type where a create starts with an
     * account id, so a key reused across the two is always detected.
     */
    String fingerprint() {
        return Fingerprints.sha256(
                String.join("\u001f", type.name(), pendingId.toString(), amount == null ? "" : Long.toString(amount)));
    }
}
