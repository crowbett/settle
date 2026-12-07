package io.github.crowbett.settle.transfer;

import io.github.crowbett.settle.account.AccountService;
import java.util.List;
import java.util.UUID;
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
     * clients cannot collide with or replay each other's transfers. Not transactional itself: when two requests race
     * on one key, the loser's transaction rolls back on the unique constraint and it then reads the winner's result.
     */
    public TransferResult create(String clientId, String idempotencyKey, CreateTransfer command) {
        String requestHash = command.fingerprint();
        var existing = store.findByIdempotencyKey(clientId, idempotencyKey);
        if (existing.isPresent()) {
            return replay(idempotencyKey, requestHash, existing.get());
        }
        try {
            TransferView created = store.insert(clientId, idempotencyKey, requestHash, command);
            log.info(
                    "Transfer {} moved {} {} from {} to {}",
                    created.id(),
                    created.amount(),
                    created.currency(),
                    created.sourceAccountId(),
                    created.destinationAccountId());
            return new TransferResult(created, false);
        } catch (DataIntegrityViolationException e) {
            TransferStore.Stored winner =
                    store.findByIdempotencyKey(clientId, idempotencyKey).orElseThrow(() -> e);
            return replay(idempotencyKey, requestHash, winner);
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
