package io.github.crowbett.settle.transfer;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The unresolved pending transfers and their deadlines. Resolving one starts by claiming it here: the claim deletes its
 * row, so of resolutions racing on one pending transfer exactly one claims it, and the others wait on the row lock until
 * that transaction ends. If it commits they find nothing to claim; if it rolls back the row is back and one of them
 * gets it. The journal's unique index on {@code pending_id} backs this up.
 */
@Component
class OpenPendingTransfers {

    private final JdbcClient jdbc;

    OpenPendingTransfers(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void add(UUID transferId, Instant expiresAt) {
        jdbc.sql("insert into open_pending_transfer (transfer_id, expires_at) values (:id, :expiresAt)")
                .param("id", transferId)
                .param("expiresAt", utc(expiresAt))
                .update();
    }

    /** True if this transaction claimed the pending transfer, false if another resolution already did. */
    @Transactional(propagation = Propagation.MANDATORY)
    boolean claim(UUID transferId) {
        return jdbc.sql("delete from open_pending_transfer where transfer_id = :id")
                        .param("id", transferId)
                        .update()
                > 0;
    }

    /** Like {@link #claim}, but only if the pending transfer has expired by {@code now}. */
    @Transactional(propagation = Propagation.MANDATORY)
    boolean claimExpired(UUID transferId, Instant now) {
        return jdbc.sql("delete from open_pending_transfer where transfer_id = :id and expires_at <= :now")
                        .param("id", transferId)
                        .param("now", utc(now))
                        .update()
                > 0;
    }

    /** Up to {@code limit} pending transfers that have expired by {@code now}, earliest deadline first. */
    List<UUID> expiredBy(Instant now, int limit) {
        return jdbc.sql("""
                        select transfer_id from open_pending_transfer
                        where expires_at <= :now
                        order by expires_at
                        limit :limit
                        """).param("now", utc(now)).param("limit", limit).query(UUID.class).list().stream()
                .map(Objects::requireNonNull) // the row mapper never yields null; JdbcClient's signature allows it
                .toList();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
