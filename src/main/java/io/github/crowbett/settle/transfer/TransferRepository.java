package io.github.crowbett.settle.transfer;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

interface TransferRepository extends JpaRepository<Transfer, UUID> {

    @EntityGraph(attributePaths = "postings")
    Optional<Transfer> findWithPostingsById(UUID id);

    @EntityGraph(attributePaths = "postings")
    Optional<Transfer> findByClientIdAndIdempotencyKey(String clientId, String idempotencyKey);

    /** The post, void or expiry that resolved a pending transfer, if any; the unique index allows at most one. */
    @EntityGraph(attributePaths = "postings")
    Optional<Transfer> findByPendingId(UUID pendingId);
}
