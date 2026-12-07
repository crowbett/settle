package io.github.crowbett.settle.transfer;

import io.github.crowbett.settle.account.AccountService;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
public class TransferService {

    private static final Logger log = LoggerFactory.getLogger(TransferService.class);

    private final TransferStore store;
    private final AccountService accounts;

    TransferService(TransferStore store, AccountService accounts) {
        this.store = store;
        this.accounts = accounts;
    }

    /**
     * Moves money exactly once per client and idempotency key. A retry with the same key and payload returns the
     * original transfer; the same key with a different payload is rejected. Keys are scoped to {@code clientId}, so
     * clients cannot collide with or replay each other's transfers. Requests racing on one key take turns on the key's
     * lock, so each one after the first replays the first's transfer; the unique constraint backs that up.
     */
    public TransferResult create(String clientId, String idempotencyKey, CreateTransfer command) {
        String requestHash = command.fingerprint();
        var existing = store.findByIdempotencyKey(clientId, idempotencyKey);
        if (existing.isPresent()) {
            return replay(idempotencyKey, requestHash, existing.get());
        }
        try {
            return switch (store.insert(clientId, idempotencyKey, requestHash, command)) {
                case TransferStore.Write.Earlier(TransferStore.Stored earlier) ->
                    replay(idempotencyKey, requestHash, earlier);
                case TransferStore.Write.Done(TransferView created) -> {
                    log.info(
                            "Transfer {} {} {} {} from {} to {}",
                            created.id(),
                            created.type() == TransferType.PENDING ? "reserved" : "moved",
                            created.amount(),
                            created.currency(),
                            created.sourceAccountId(),
                            created.destinationAccountId());
                    yield new TransferResult(created, false);
                }
            };
        } catch (DataIntegrityViolationException e) {
            TransferStore.Stored winner =
                    store.findByIdempotencyKey(clientId, idempotencyKey).orElseThrow(() -> e);
            return replay(idempotencyKey, requestHash, winner);
        }
    }

    /**
     * Posts a pending transfer: moves {@code amount} of it, or all of it when null, and releases the rest. Exactly once
     * per client and idempotency key, like {@link #create}; and whatever the keys, a pending transfer is resolved once:
     * a post or void that loses a race gets {@link PendingTransferResolvedException}.
     */
    public TransferResult post(String clientId, String idempotencyKey, UUID pendingId, @Nullable Long amount) {
        return resolve(clientId, idempotencyKey, ResolvePendingTransfer.post(pendingId, amount));
    }

    /** Voids a pending transfer, releasing all of it; idempotent and resolved once, like {@link #post}. */
    public TransferResult voidPending(String clientId, String idempotencyKey, UUID pendingId) {
        return resolve(clientId, idempotencyKey, ResolvePendingTransfer.voiding(pendingId));
    }

    private TransferResult resolve(String clientId, String idempotencyKey, ResolvePendingTransfer command) {
        String requestHash = command.fingerprint();
        var existing = store.findByIdempotencyKey(clientId, idempotencyKey);
        if (existing.isPresent()) {
            return replay(idempotencyKey, requestHash, existing.get());
        }
        try {
            return switch (store.resolve(clientId, idempotencyKey, requestHash, command)) {
                case TransferStore.Write.Earlier(TransferStore.Stored earlier) ->
                    replay(idempotencyKey, requestHash, earlier);
                case TransferStore.Write.Done(TransferView resolution) -> {
                    log.info(
                            "Pending transfer {} resolved by {} transfer {} of {} {}",
                            command.pendingId(),
                            resolution.type(),
                            resolution.id(),
                            resolution.amount(),
                            resolution.currency());
                    yield new TransferResult(resolution, false);
                }
            };
        } catch (DataIntegrityViolationException e) {
            // Either a racing request with the same key won, or, should the claim ever let two through, the unique
            // index on pending_id stopped the second resolution.
            var winner = store.findByIdempotencyKey(clientId, idempotencyKey);
            if (winner.isPresent()) {
                return replay(idempotencyKey, requestHash, winner.get());
            }
            var resolution = store.findResolution(command.pendingId());
            if (resolution.isPresent()) {
                throw new PendingTransferResolvedException(command.pendingId(), resolution.get());
            }
            throw e;
        }
    }

    /** A transfer is visible to the owners of its two accounts and reported as missing to everyone else. */
    public TransferView get(UUID id, String clientId) {
        TransferView transfer = store.findById(id).orElseThrow(() -> new TransferNotFoundException(id));
        if (!accounts.ownsAny(clientId, List.of(transfer.sourceAccountId(), transfer.destinationAccountId()))) {
            throw TransferNotFoundException.concealingDenial(id);
        }
        return transfer;
    }

    /** Returns up to {@code limit} postings on the client's account with a posting id greater than {@code after}. */
    public StatementPage statement(UUID accountId, String clientId, long after, int limit) {
        accounts.requireOwned(accountId, clientId);
        List<StatementLine> lines = store.statement(accountId, after, limit);
        Long next = lines.size() == limit ? lines.getLast().postingId() : null;
        return new StatementPage(lines, next);
    }

    private static TransferResult replay(String idempotencyKey, String requestHash, TransferStore.Stored stored) {
        if (!stored.requestHash().equals(requestHash)) {
            throw new IdempotencyKeyReusedException(idempotencyKey);
        }
        return new TransferResult(stored.view(), true);
    }
}
