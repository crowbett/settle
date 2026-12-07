package io.github.crowbett.settle.transfer;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Serialises requests that share a client and idempotency key. Each takes a transaction-scoped advisory lock on the
 * pair before it reads or changes anything, so a duplicate waits until the first commits or rolls back and then finds
 * the first's transfer to replay, instead of racing it for the same funds or the same pending transfer and being
 * refused. The lock is the transaction's first and only one, so it cannot deadlock with row locks; two keys whose hashes
 * collide merely wait for each other.
 */
@Component
class IdempotencyLocks {

    private final JdbcClient jdbc;

    IdempotencyLocks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Blocks until this transaction holds the lock for {@code clientId} and {@code idempotencyKey}. */
    @Transactional(propagation = Propagation.MANDATORY)
    void lock(String clientId, String idempotencyKey) {
        jdbc.sql("select 1 from pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", String.join("\u001f", clientId, idempotencyKey))
                .query(Integer.class)
                .single();
    }
}
