package io.github.crowbett.settle.account;

import java.time.Clock;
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
    private final Clock clock;

    AccountService(AccountRepository accounts, Clock clock) {
        this.accounts = accounts;
        this.clock = clock;
    }

    @Transactional
    public AccountView open(String name, String currencyCode, AccountKind kind) {
        Account account = new Account(name, Currency.getInstance(currencyCode), kind, clock.instant());
        return accounts.save(account).toView();
    }

    @Transactional(readOnly = true)
    public AccountView get(UUID id) {
        return accounts.findById(id).map(Account::toView).orElseThrow(() -> new AccountNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public void requireExists(UUID id) {
        if (!accounts.existsById(id)) {
            throw new AccountNotFoundException(id);
        }
    }

    /**
     * Locks every account involved, then applies all changes or none. Must run inside the caller's transaction so the
     * balance updates commit atomically with whatever records them.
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
            account.apply(change.delta());
        }
    }
}
