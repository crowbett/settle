package io.github.crowbett.settle.transfer;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Releases the money held by pending transfers whose timeout has passed, by recording an {@code EXPIRY} resolution for
 * each. Every expiry is its own transaction and claims its pending transfer first, so instances running this at once,
 * or a client posting at the deadline, cannot resolve one twice: whoever claims second finds nothing to do.
 */
@Component
class PendingTransferExpiry {

    static final int BATCH_SIZE = 100;
    private static final Logger log = LoggerFactory.getLogger(PendingTransferExpiry.class);

    private final OpenPendingTransfers openPending;
    private final TransferStore store;
    private final Clock clock;

    PendingTransferExpiry(OpenPendingTransfers openPending, TransferStore store, Clock clock) {
        this.openPending = openPending;
        this.store = store;
        this.clock = clock;
    }

    /**
     * Expires everything due by now, a batch at a time, and returns how many this run expired. Stops early when a whole
     * batch fails, so a pending transfer that cannot be expired is logged and retried next run instead of looping.
     */
    @Scheduled(
            fixedDelayString = "${settle.pending-transfers.expiry-interval:PT15S}",
            initialDelayString = "${settle.pending-transfers.expiry-interval:PT15S}")
    int expireDue() {
        Instant now = clock.instant();
        int expired = 0;
        List<UUID> due;
        do {
            due = openPending.expiredBy(now, BATCH_SIZE);
            int before = expired;
            for (UUID pendingId : due) {
                expired += expire(pendingId, now);
            }
            if (expired == before && !due.isEmpty()) {
                break;
            }
        } while (due.size() == BATCH_SIZE);
        if (expired > 0) {
            log.info("Expired {} pending transfers", expired);
        }
        return expired;
    }

    private int expire(UUID pendingId, Instant now) {
        try {
            return store.expire(pendingId, now).isPresent() ? 1 : 0;
        } catch (RuntimeException e) {
            log.error("Could not expire pending transfer {}", pendingId, e);
            return 0;
        }
    }
}
