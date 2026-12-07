package io.github.crowbett.settle.transfer;

import java.time.Duration;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A request to move {@code amount} minor units of {@code currency} from one account to another. With a {@code timeout}
 * the transfer is pending: the amount is reserved until it is posted or voided, or released when the timeout passes.
 */
public record CreateTransfer(
        UUID sourceAccountId,
        UUID destinationAccountId,
        long amount,
        String currency,
        @Nullable String description,
        @Nullable Duration timeout) {

    public CreateTransfer {
        if (amount <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        if (sourceAccountId.equals(destinationAccountId)) {
            throw new SameAccountException(sourceAccountId);
        }
        if (timeout != null && (timeout.isNegative() || timeout.isZero())) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    /** An immediate transfer. */
    public CreateTransfer(
            UUID sourceAccountId,
            UUID destinationAccountId,
            long amount,
            String currency,
            @Nullable String description) {
        this(sourceAccountId, destinationAccountId, amount, currency, description, null);
    }

    /** A pending transfer that reserves the amount for at most {@code timeout}. */
    public static CreateTransfer pending(
            UUID sourceAccountId,
            UUID destinationAccountId,
            long amount,
            String currency,
            @Nullable String description,
            Duration timeout) {
        return new CreateTransfer(sourceAccountId, destinationAccountId, amount, currency, description, timeout);
    }

    /**
     * A stable hash of the request, so a reused idempotency key with a different payload can be detected. An immediate
     * transfer hashes exactly as it did before pending transfers existed, so retries spanning an upgrade still replay.
     */
    String fingerprint() {
        String canonical = String.join(
                "\u001f",
                sourceAccountId.toString(),
                destinationAccountId.toString(),
                Long.toString(amount),
                currency,
                description == null ? "" : description);
        if (timeout != null) {
            canonical = String.join("\u001f", canonical, "pending", timeout.toString());
        }
        return Fingerprints.sha256(canonical);
    }
}
