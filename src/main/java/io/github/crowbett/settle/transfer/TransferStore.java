package io.github.crowbett.settle.transfer;

import io.github.crowbett.settle.account.AccountService;
import io.github.crowbett.settle.account.BalanceChange;
import io.github.crowbett.settle.audit.AuditEvent;
import io.github.crowbett.settle.audit.AuditLog;
import io.github.crowbett.settle.shared.Money;
import java.time.Clock;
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

    private final TransferRepository transfers;
    private final PostingRepository postings;
    private final AccountService accounts;
    private final AuditLog audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    TransferStore(
            TransferRepository transfers,
            PostingRepository postings,
            AccountService accounts,
            AuditLog audit,
            ApplicationEventPublisher events,
            Clock clock) {
        this.transfers = transfers;
        this.postings = postings;
        this.accounts = accounts;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Moves the money, journals it, records it in the audit trail and publishes {@link TransferCompleted}, all in one
     * transaction.
     */
    @Transactional
    TransferView insert(String clientId, String idempotencyKey, String requestHash, CreateTransfer command) {
        accounts.requireOwned(command.sourceAccountId(), clientId);
        Money amount = Money.of(command.amount(), command.currency());
        accounts.applyBalanceChanges(List.of(
                new BalanceChange(command.sourceAccountId(), amount.negate()),
                new BalanceChange(command.destinationAccountId(), amount)));
        Transfer transfer = new Transfer(clientId, idempotencyKey, requestHash, command, clock.instant());
        TransferView created = transfers.saveAndFlush(transfer).toView();
        audit.record(AuditEvent.success(clientId, "transfer.create", "transfer/" + created.id()));
        events.publishEvent(TransferCompleted.of(clientId, created));
        return created;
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
    List<StatementLine> statement(UUID accountId, long after, int limit) {
        return postings.findStatement(accountId, after, Limit.of(limit));
    }
}
