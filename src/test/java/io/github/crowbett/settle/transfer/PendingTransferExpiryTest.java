package io.github.crowbett.settle.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.crowbett.settle.IntegrationTest;
import io.github.crowbett.settle.TestClock;
import io.github.crowbett.settle.account.AccountKind;
import io.github.crowbett.settle.account.AccountService;
import io.github.crowbett.settle.account.AccountView;
import io.github.crowbett.settle.audit.AuditEvent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Expired holds free their funds, once, and only after their timeout. */
@IntegrationTest
class PendingTransferExpiryTest {

    private static final String CLIENT = "expiry-test";
    private static final Duration TIMEOUT = Duration.ofMinutes(10);

    @Autowired
    PendingTransferExpiry expiry;

    @Autowired
    TransferService transfers;

    @Autowired
    AccountService accounts;

    @Autowired
    TestClock clock;

    @Autowired
    JdbcClient jdbc;

    UUID alice;
    UUID bob;

    @BeforeEach
    void openAccounts() {
        UUID treasury =
                accounts.open(CLIENT, "treasury", "USD", AccountKind.SYSTEM).id();
        alice = accounts.open(CLIENT, "alice", "USD", AccountKind.CUSTOMER).id();
        bob = accounts.open(CLIENT, "bob", "USD", AccountKind.CUSTOMER).id();
        transfers.create(CLIENT, key(), new CreateTransfer(treasury, alice, 1_000, "USD", null));
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void anExpiredPendingTransferFreesItsFunds() {
        TransferView pending = hold(600);

        expiry.expireDue();
        assertThat(accounts.get(alice, CLIENT).pendingDebits())
                .as("not yet due")
                .isEqualTo(600);

        clock.advance(TIMEOUT);
        expiry.expireDue();

        assertThat(accounts.get(alice, CLIENT))
                .extracting(AccountView::balance, AccountView::pendingDebits, AccountView::availableBalance)
                .containsExactly(1_000L, 0L, 1_000L);
        assertThat(accounts.get(bob, CLIENT))
                .extracting(AccountView::balance, AccountView::pendingCredits)
                .containsExactly(0L, 0L);
        assertThatThrownBy(() -> transfers.post(CLIENT, key(), pending.id(), null))
                .isInstanceOf(PendingTransferResolvedException.class)
                .hasMessageContaining("EXPIRY");
        assertThat(jdbc.sql("""
                        select count(*) from audit_event
                        where actor = :actor and action = 'transfer.expire' and resource = :resource
                        """)
                        .param("actor", AuditEvent.SYSTEM)
                        .param("resource", "transfer/" + resolutionOf(pending).id())
                        .query(Long.class)
                        .single())
                .isOne();
    }

    @Test
    void theExpiryRecordsAnExpiryTransferThatMovesNoMoney() {
        TransferView pending = hold(250);
        clock.advance(TIMEOUT);

        expiry.expireDue();

        TransferView resolution = resolutionOf(pending);
        assertThat(resolution.type()).isEqualTo(TransferType.EXPIRY);
        assertThat(resolution.amount()).isEqualTo(250);
        assertThat(resolution.postings()).isEmpty();
        assertThat(transfers.get(resolution.id(), CLIENT).pendingId()).isEqualTo(pending.id());
    }

    @Test
    void aResolvedPendingTransferIsNotExpiredAgain() {
        TransferView pending = hold(300);
        transfers.post(CLIENT, key(), pending.id(), 100L);
        clock.advance(TIMEOUT);

        expiry.expireDue();

        assertThat(resolutionOf(pending).type()).isEqualTo(TransferType.POST);
        assertThat(accounts.get(alice, CLIENT))
                .extracting(AccountView::balance, AccountView::pendingDebits)
                .containsExactly(900L, 0L);
    }

    @Test
    void expiresMoreThanOneBatchInARun() {
        List<TransferView> pending = new ArrayList<>();
        for (int i = 0; i < PendingTransferExpiry.BATCH_SIZE + 5; i++) {
            pending.add(hold(1));
        }
        clock.advance(TIMEOUT);

        assertThat(expiry.expireDue()).isGreaterThanOrEqualTo(pending.size());

        assertThat(accounts.get(alice, CLIENT).pendingDebits()).isZero();
        assertThat(pending).allSatisfy(p -> assertThat(resolutionOf(p).type()).isEqualTo(TransferType.EXPIRY));
    }

    private TransferView hold(long amount) {
        return transfers
                .create(CLIENT, key(), CreateTransfer.pending(alice, bob, amount, "USD", null, TIMEOUT))
                .transfer();
    }

    private TransferView resolutionOf(TransferView pending) {
        UUID id = jdbc.sql("select id from transfer where pending_id = ?")
                .param(pending.id())
                .query(UUID.class)
                .single();
        return transfers.get(id, CLIENT);
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
