package io.github.crowbett.settle.transfer;

import io.github.crowbett.settle.shared.DomainException;
import io.github.crowbett.settle.shared.ProblemType;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The pending transfer was already posted, voided or expired; a racing post and void can only both see this. */
public final class PendingTransferResolvedException extends DomainException {

    private final @Nullable TransferView resolution;

    PendingTransferResolvedException(UUID pendingId, @Nullable TransferView resolution) {
        super(ProblemType.PENDING_TRANSFER_RESOLVED, detail(pendingId, resolution));
        this.resolution = resolution;
    }

    /** {@code resolutionType} (POST, VOID or EXPIRY) and {@code resolutionId}, when the resolution is known. */
    @Override
    public Map<String, Object> properties() {
        if (resolution == null) {
            return Map.of();
        }
        return Map.of("resolutionType", resolution.type().name(), "resolutionId", resolution.id());
    }

    private static String detail(UUID pendingId, @Nullable TransferView resolution) {
        if (resolution == null) {
            return "Pending transfer " + pendingId + " is already resolved";
        }
        return "Pending transfer " + pendingId + " was already resolved by " + resolution.type() + " transfer "
                + resolution.id();
    }
}
