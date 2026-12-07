package io.github.crowbett.settle.transfer;

import io.github.crowbett.settle.account.AccountService;
import io.github.crowbett.settle.account.BalanceChange;
import io.github.crowbett.settle.audit.AuditEvent;
import io.github.crowbett.settle.audit.AuditLog;
import io.github.crowbett.settle.shared.Money;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Transactional persistence for transfers. Kept apart from {@link TransferService} so its transactions are proxied. */
@Component
class TransferStore {

    record Stored(TransferView view, String requestHash) {}

    /** What a write did: made a transfer, or found the one an earlier request with the same key made. */
    sealed interface Write {
        record Done(TransferView view) implements Write {}

        record Earlier(Stored stored) implements Write {}
    }

    private final TransferRepository transfers;
    private final PostingRepository postings;
    private final OpenPendingTransfers openPending;
    private final IdempotencyLocks locks;
    private final AccountService accounts;
    private final AuditLog audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    TransferStore(
            TransferRepository transfers,
            PostingRepository postings,
            OpenPendingTransfers openPending,
            IdempotencyLocks locks,
            AccountService accounts,
            AuditLog audit,
            ApplicationEventPublisher events,
            Clock clock) {
        this.transfers = transfers;
        this.postings = postings;
        this.openPending = openPending;
        this.locks = locks;
        this.accounts = accounts;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Moves the money, or for a pending transfer reserves it, journals it and records it in the audit trail, all in
     * one transaction, publishing {@link TransferCompleted} if money moved. Holds the key's lock first, so if a request
     * with the same key got there first this returns its transfer and changes nothing.
     */
    @Transactional
    Write insert(String clientId, String idempotencyKey, String requestHash, CreateTransfer command) {
        var earlier = lockKey(clientId, idempotencyKey);
        if (earlier.isPresent()) {
            return new Write.Earlier(earlier.get());
        }
        accounts.requireOwned(command.sourceAccountId(), clientId);
        Money amount = Money.of(command.amount(), command.currency());
        Transfer transfer = Transfer.create(clientId, idempotencyKey, requestHash, command, clock.instant());
        if (transfer.type() == TransferType.PENDING) {
            accounts.applyBalanceChanges(List.of(
                    BalanceChange.pendingDebit(command.sourceAccountId(), amount),
                    BalanceChange.pendingCredit(command.destinationAccountId(), amount)));
        } else {
            accounts.applyBalanceChanges(List.of(
                    BalanceChange.posted(command.sourceAccountId(), amount.negate()),
                    BalanceChange.posted(command.destinationAccountId(), amount)));
        }
        Transfer saved = transfers.saveAndFlush(transfer);
        TransferView created = saved.toView();
        if (saved.type() == TransferType.PENDING) {
            openPending.add(created.id(), saved.expiresAt());
            events.publishEvent(PendingTransferEvent.of(created, clientId, created.amount()));
        } else {
            events.publishEvent(TransferCompleted.of(clientId, created));
        }
        audit.record(AuditEvent.success(clientId, "transfer.create", "transfer/" + created.id()));
        return new Write.Done(created);
    }

    /**
     * Posts or voids a pending transfer the client owns, in one transaction: claims it, releases what it reserved,
     * moves the posted amount, and journals the resolution. Throws if it is not pending, already resolved, expired, or
     * the post asks for more than it holds. Like {@link #insert}, returns the earlier transfer if a request with the
     * same key got there first.
     */
    @Transactional
    Write resolve(String clientId, String idempotencyKey, String requestHash, ResolvePendingTransfer command) {
        var earlier = lockKey(clientId, idempotencyKey);
        if (earlier.isPresent()) {
            return new Write.Earlier(earlier.get());
        }
        UUID pendingId = command.pendingId();
        Transfer pending = transfers.findById(pendingId).orElseThrow(() -> new TransferNotFoundException(pendingId));
        if (!accounts.ownsAny(clientId, List.of(pending.sourceAccountId()))) {
            throw TransferNotFoundException.concealingDenial(pendingId);
        }
        if (pending.type() != TransferType.PENDING) {
            throw new TransferNotPendingException(pendingId, pending.type());
        }
        if (!openPending.claim(pendingId)) {
            throw new PendingTransferResolvedException(
                    pendingId, findResolution(pendingId).orElse(null));
        }
        Instant now = clock.instant();
        if (!now.isBefore(pending.expiresAt())) {
            throw new PendingTransferExpiredException(pendingId, pending.expiresAt());
        }
        long amount = command.amount() == null ? pending.amount() : command.amount();
        if (amount > pending.amount()) {
            throw new AmountExceedsPendingException(pendingId, amount, pending.amount());
        }
        TransferView resolution =
                settle(pending, pending.resolve(command.type(), amount, idempotencyKey, requestHash, now));
        String action = command.type() == TransferType.POST ? "transfer.post" : "transfer.void";
        audit.record(AuditEvent.success(clientId, action, "transfer/" + resolution.id()));
        return new Write.Done(resolution);
    }

    /**
     * Takes the lock for the key, then looks for a transfer an earlier request made with it. Read after the lock, so
     * it sees anything a request holding the lock before us committed.
     */
    private Optional<Stored> lockKey(String clientId, String idempotencyKey) {
        locks.lock(clientId, idempotencyKey);
        return transfers
                .findByClientIdAndIdempotencyKey(clientId, idempotencyKey)
                .map(t -> new Stored(t.toView(), t.requestHash()));
    }

    /**
     * Expires a pending transfer whose timeout has passed by {@code now}, releasing all it reserved. Returns empty if
     * it was resolved first or has not expired. The expiry belongs to the client that created the pending transfer,
     * under a random idempotency key, since no request names it and none can replay it; the audit trail records the
     * system as its actor.
     */
    @Transactional
    Optional<TransferView> expire(UUID pendingId, Instant now) {
        if (!openPending.claimExpired(pendingId, now)) {
            return Optional.empty();
        }
        Transfer pending = transfers
                .findById(pendingId)
                .orElseThrow(() -> new IllegalStateException("open pending transfer " + pendingId + " is missing"));
        String requestHash =
                Fingerprints.sha256(String.join("\u001f", TransferType.EXPIRY.name(), pendingId.toString()));
        Transfer expiry = pending.resolve(
                TransferType.EXPIRY, pending.amount(), UUID.randomUUID().toString(), requestHash, now);
        TransferView expired = settle(pending, expiry);
        audit.record(AuditEvent.success(AuditEvent.SYSTEM, "transfer.expire", "transfer/" + expired.id()));
        return Optional.of(expired);
    }

    /**
     * Releases everything {@code pending} reserved, moves the resolution's amount if it is a post, and journals the
     * resolution, publishing its {@link PendingTransferEvent}, and {@link TransferCompleted} for a post. The caller has
     * claimed {@code pending}.
     */
    private TransferView settle(Transfer pending, Transfer resolution) {
        Money reserved = Money.of(pending.amount(), pending.currency());
        List<BalanceChange> changes = new ArrayList<>(List.of(
                BalanceChange.pendingDebit(pending.sourceAccountId(), reserved.negate()),
                BalanceChange.pendingCredit(pending.destinationAccountId(), reserved.negate())));
        if (resolution.type().movesMoney()) {
            Money moved = Money.of(resolution.amount(), resolution.currency());
            changes.add(BalanceChange.posted(pending.sourceAccountId(), moved.negate()));
            changes.add(BalanceChange.posted(pending.destinationAccountId(), moved));
        }
        accounts.applyBalanceChanges(changes);
        TransferView saved = transfers.saveAndFlush(resolution).toView();
        if (resolution.type().movesMoney()) {
            events.publishEvent(TransferCompleted.of(pending.clientId(), saved));
        }
        events.publishEvent(PendingTransferEvent.of(saved, pending.clientId(), pending.amount()));
        return saved;
    }

    @Transactional(readOnly = true)
    Optional<Stored> findByIdempotencyKey(String clientId, String idempotencyKey) {
        return transfers
                .findByClientIdAndIdempotencyKey(clientId, idempotencyKey)
                .map(t -> new Stored(t.toView(), t.requestHash()));
    }

    @Transactional(readOnly = true)
    Optional<TransferView> findById(UUID id) {
        return transfers.findWithPostingsById(id).map(Transfer::toView);
    }

    @Transactional(readOnly = true)
    Optional<TransferView> findResolution(UUID pendingId) {
        return transfers.findByPendingId(pendingId).map(Transfer::toView);
    }

    @Transactional(readOnly = true)
    List<StatementLine> statement(UUID accountId, long after, int limit) {
        return postings.findStatement(accountId, after, Limit.of(limit));
    }
}
