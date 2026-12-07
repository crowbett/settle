package io.github.crowbett.settle.transfer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** A request to move {@code amount} minor units of {@code currency} from one account to another. */
public record CreateTransfer(
        UUID sourceAccountId,
        UUID destinationAccountId,
        long amount,
        String currency,
        @Nullable String description) {

    public CreateTransfer {
        if (amount <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        if (sourceAccountId.equals(destinationAccountId)) {
            throw new SameAccountException(sourceAccountId);
        }
    }

    /** A stable hash of the request, so a reused idempotency key with a different payload can be detected. */
    String fingerprint() {
        String canonical = String.join(
                "\u001f",
                sourceAccountId.toString(),
                destinationAccountId.toString(),
                Long.toString(amount),
                currency,
                description == null ? "" : description);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }
}
