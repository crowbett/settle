package io.github.crowbett.settle.account;

import io.github.crowbett.settle.audit.AuditEvent;
import io.github.crowbett.settle.audit.AuditLog;
import java.time.Clock;
import java.util.Collection;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

    private final AccountRepository accounts;
    private final AuditLog audit;
    private final Clock clock;

    AccountService(AccountRepository accounts, AuditLog audit, Clock clock) {
        this.accounts = accounts;
        this.audit = audit;
        this.clock = clock;
    }

    /** Opens the account and records it in the audit trail, atomically. */
    @Transactional
    public AccountView open(String ownerId, String name, String currencyCode, AccountKind kind) {
        Account account = new Account(ownerId, name, Currency.getInstance(currencyCode), kind, clock.instant());
        AccountView opened = accounts.save(account).toView();
        audit.record(AuditEvent.success(ownerId, "account.open", "account/" + opened.id()));
        return opened;
    }

    /** Another client's account is reported exactly like a missing one, so its existence is not revealed. */
    @Transactional(readOnly = true)
    public AccountView get(UUID id, String ownerId) {
        Account account = accounts.findById(id).orElseThrow(() -> new AccountNotFoundException(id));
        if (!account.isOwnedBy(ownerId)) {
            throw AccountNotFoundException.concealingDenial(id);
        }
        return account.toView();
    }

    /** Throws {@link AccountNotFoundException} unless {@code ownerId} owns the account. */
    @Transactional(readOnly = true)
    public void requireOwned(UUID id, String ownerId) {
        String owner = accounts.findOwnerIdById(id).orElseThrow(() -> new AccountNotFoundException(id));
        if (!owner.equals(ownerId)) {
            throw AccountNotFoundException.concealingDenial(id);
        }
    }

    @Transactional(readOnly = true)
    public boolean ownsAny(String ownerId, Collection<UUID> ids) {
        return accounts.existsByIdInAndOwnerId(ids, ownerId);
    }

    /**
     * Locks every account involved, applies all changes, then checks each account's limits on the result: all changes
     * or none. Must run inside the caller's transaction so the updates commit atomically with whatever records them.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void applyBalanceChanges(List<BalanceChange> changes) {
        List<UUID> ids =
                changes.stream().map(BalanceChange::accountId).distinct().toList();
        Map<UUID, Account> locked =
                accounts.findAllByIdForUpdate(ids).stream().collect(Collectors.toMap(Account::id, Function.identity()));
        for (BalanceChange change : changes) {
            Account account = locked.get(change.accountId());
            if (account == null) {
                throw new AccountNotFoundException(change.accountId());
            }
            account.apply(change);
        }
        locked.values().forEach(Account::checkLimits);
    }
}
