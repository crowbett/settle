package io.github.crowbett.settle.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.crowbett.settle.IntegrationTest;
import io.github.crowbett.settle.account.AccountKind;
import io.github.crowbett.settle.account.AccountService;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** The database itself refuses to unbalance or rewrite the journal, even when the application is bypassed. */
@IntegrationTest
class LedgerSchemaTest {

    private static final String CLIENT = "schema-test";

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    AccountService accounts;

    @Autowired
    TransferService transfers;

    @Test
    void anUnbalancedTransferFailsAtCommit() {
        UUID from = accounts.open(CLIENT, "from", "USD", AccountKind.SYSTEM).id();
        UUID to = accounts.open(CLIENT, "to", "USD", AccountKind.SYSTEM).id();
        UUID transfer = UUID.randomUUID();

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    jdbc.sql("""
                            insert into transfer (id, client_id, idempotency_key, request_hash, type,
                                source_account_id, destination_account_id, amount, currency, created_at)
                            values (?, 'schema-test', ?, 'x', 'IMMEDIATE', ?, ?, 10, 'USD', ?)
                            """)
                            .params(
                                    transfer,
                                    UUID.randomUUID().toString(),
                                    from,
                                    to,
                                    OffsetDateTime.now(ZoneOffset.UTC))
                            .update();
                    insertPosting(transfer, from, -10);
                    insertPosting(transfer, to, 9);
                }))
                .isInstanceOf(DataAccessException.class)
                .hasStackTraceContaining("is not balanced");
    }

    @Test
    void aPostingAddedToACommittedTransferFailsAtCommit() {
        UUID treasury =
                accounts.open(CLIENT, "treasury", "USD", AccountKind.SYSTEM).id();
        UUID alice = accounts.open(CLIENT, "alice", "USD", AccountKind.CUSTOMER).id();
        UUID transfer = transfers
                .create(CLIENT, UUID.randomUUID().toString(), new CreateTransfer(treasury, alice, 10, "USD", null))
                .transfer()
                .id();

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> insertPosting(transfer, alice, 5)))
                .isInstanceOf(DataAccessException.class)
                .hasStackTraceContaining("is not balanced");
        assertThat(jdbc.sql("select count(*) from posting where transfer_id = ?")
                        .param(transfer)
                        .query(Long.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    void aBalancedPairAddedToACommittedTransferFailsAtCommit() {
        UUID treasury =
                accounts.open(CLIENT, "treasury", "USD", AccountKind.SYSTEM).id();
        UUID alice = accounts.open(CLIENT, "alice", "USD", AccountKind.CUSTOMER).id();
        UUID mallory =
                accounts.open(CLIENT, "mallory", "USD", AccountKind.CUSTOMER).id();
        UUID transfer = transfers
                .create(CLIENT, UUID.randomUUID().toString(), new CreateTransfer(treasury, alice, 10, "USD", null))
                .transfer()
                .id();

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    insertPosting(transfer, treasury, -5);
                    insertPosting(transfer, mallory, 5);
                }))
                .isInstanceOf(DataAccessException.class)
                .hasStackTraceContaining("is not balanced");
    }

    @Test
    void postingsCannotBeEditedOrDeleted() {
        UUID treasury =
                accounts.open(CLIENT, "treasury", "USD", AccountKind.SYSTEM).id();
        UUID alice = accounts.open(CLIENT, "alice", "USD", AccountKind.CUSTOMER).id();
        transfers.create(
                "schema-test", UUID.randomUUID().toString(), new CreateTransfer(treasury, alice, 10, "USD", null));

        assertThatThrownBy(() -> jdbc.sql("update posting set amount = amount * 2 where account_id = ?")
                        .param(alice)
                        .update())
                .hasStackTraceContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("delete from transfer where destination_account_id = ?")
                        .param(alice)
                        .update())
                .hasStackTraceContaining("append-only");
        assertThat(accounts.get(alice, CLIENT).balance()).isEqualTo(10);
    }

    @Test
    void customerBalancesCannotGoNegativeEvenByDirectWrite() {
        UUID alice = accounts.open(CLIENT, "alice", "USD", AccountKind.CUSTOMER).id();

        // customer_balance_non_negative and customer_available_non_negative both forbid it; Postgres names the first.
        assertThatThrownBy(() -> jdbc.sql("update account set balance = -1 where id = ?")
                        .param(alice)
                        .update())
                .hasStackTraceContaining("violates check constraint \"customer_");
    }

    @Test
    void accountsCannotLoseOrChangeTheirOwnerEvenByDirectWrite() {
        UUID alice = accounts.open(CLIENT, "alice", "USD", AccountKind.CUSTOMER).id();

        assertThatThrownBy(() -> jdbc.sql("""
                        insert into account (id, owner_id, name, currency, kind, created_at)
                        values (:id, '', 'orphan', 'USD', 'CUSTOMER', now())
                        """).param("id", UUID.randomUUID()).update())
                .hasStackTraceContaining("has no owner");
        assertThatThrownBy(() -> jdbc.sql("update account set owner_id = 'someone-else' where id = :id")
                        .param("id", alice)
                        .update())
                .hasStackTraceContaining("cannot change owner");
        assertThat(accounts.get(alice, CLIENT).name()).isEqualTo("alice");
    }

    @Test
    void customersCannotSpendHeldMoneyEvenByDirectWrite() {
        UUID treasury =
                accounts.open(CLIENT, "treasury", "USD", AccountKind.SYSTEM).id();
        UUID alice = accounts.open(CLIENT, "alice", "USD", AccountKind.CUSTOMER).id();
        transfers.create(CLIENT, UUID.randomUUID().toString(), new CreateTransfer(treasury, alice, 10, "USD", null));

        assertThatThrownBy(() -> jdbc.sql("update account set pending_debits = 11 where id = ?")
                        .param(alice)
                        .update())
                .hasStackTraceContaining("customer_available_non_negative");
        assertThatThrownBy(() -> jdbc.sql("update account set pending_credits = -1 where id = ?")
                        .param(alice)
                        .update())
                .hasStackTraceContaining("account_pending_non_negative");
    }

    @Test
    void aPendingTransferIsResolvedOnlyOnceEvenByDirectWrite() {
        TransferView pending = pendingTransfer(100);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    claim(pending);
                    insertResolution(pending, "VOID", 100);
                    insertResolution(pending, "VOID", 100);
                }))
                .hasStackTraceContaining("transfer_pending_id_key");
    }

    @Test
    void aResolutionMustClaimAndMatchItsPendingTransferEvenByDirectWrite() {
        TransferView pending = pendingTransfer(100);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> insertResolution(pending, "VOID", 100)))
                .hasStackTraceContaining("was not claimed");
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    claim(pending);
                    insertResolution(pending, "POST", 101);
                }))
                .hasStackTraceContaining("resolves a different amount");
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    claim(pending);
                    insertResolution(pending, "VOID", 99);
                }))
                .hasStackTraceContaining("resolves a different amount");
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    claim(pending);
                    insertResolution(pending, "EXPIRY", 100);
                }))
                .hasStackTraceContaining("wrong side of its expiry");
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    claim(pending);
                    UUID voided = insertResolution(pending, "VOID", 100);
                    insertPosting(voided, pending.sourceAccountId(), -100);
                    insertPosting(voided, pending.destinationAccountId(), 100);
                }))
                .hasStackTraceContaining("moves no money");
        assertThat(openPendingTransfers(pending))
                .as("every attempt rolled back")
                .isOne();
    }

    @Test
    void theOpenListMirrorsTheJournalEvenByDirectWrite() {
        TransferView pending = pendingTransfer(100);

        assertThatThrownBy(() -> claim(pending))
                .as("a claim must commit with a resolution")
                .hasStackTraceContaining("left the open list unresolved");
        assertThatThrownBy(() -> jdbc.sql("""
                        insert into transfer (id, client_id, idempotency_key, request_hash, type, source_account_id,
                            destination_account_id, amount, currency, created_at, expires_at)
                        values (:id, :client, :key, 'x', 'PENDING', :source, :destination, 5, 'USD', now(),
                            now() + interval '1 hour')
                        """)
                        .param("id", UUID.randomUUID())
                        .param("client", CLIENT)
                        .param("key", UUID.randomUUID().toString())
                        .param("source", pending.sourceAccountId())
                        .param("destination", pending.destinationAccountId())
                        .update())
                .as("a pending transfer must commit listed")
                .hasStackTraceContaining("is not listed as open");
        assertThat(openPendingTransfers(pending)).isOne();
    }

    @Test
    void onlyUnresolvedPendingTransfersCanBeListedEvenByDirectWrite() {
        TransferView pending = pendingTransfer(100);
        TransferView voided = transfers
                .voidPending(CLIENT, UUID.randomUUID().toString(), pending.id())
                .transfer();
        TransferView open = pendingTransfer(100);

        for (UUID unlistable : List.of(pending.id(), voided.id())) {
            assertThatThrownBy(() -> list(unlistable, OffsetDateTime.now(ZoneOffset.UTC)))
                    .hasStackTraceContaining("is not an unresolved pending transfer");
        }
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    claim(open);
                    list(open.id(), OffsetDateTime.now(ZoneOffset.UTC).plusYears(1));
                }))
                .as("a pending transfer keeps its own deadline")
                .hasStackTraceContaining("is not an unresolved pending transfer");
    }

    private void list(UUID transferId, OffsetDateTime expiresAt) {
        jdbc.sql("insert into open_pending_transfer (transfer_id, expires_at) values (?, ?)")
                .params(transferId, expiresAt)
                .update();
    }

    private TransferView pendingTransfer(long amount) {
        UUID treasury =
                accounts.open(CLIENT, "treasury", "USD", AccountKind.SYSTEM).id();
        UUID merchant =
                accounts.open(CLIENT, "merchant", "USD", AccountKind.SYSTEM).id();
        return transfers
                .create(
                        CLIENT,
                        UUID.randomUUID().toString(),
                        CreateTransfer.pending(treasury, merchant, amount, "USD", null, Duration.ofHours(1)))
                .transfer();
    }

    private void claim(TransferView pending) {
        jdbc.sql("delete from open_pending_transfer where transfer_id = ?")
                .param(pending.id())
                .update();
    }

    private long openPendingTransfers(TransferView pending) {
        return jdbc.sql("select count(*) from open_pending_transfer where transfer_id = ?")
                .param(pending.id())
                .query(Long.class)
                .single();
    }

    private UUID insertResolution(TransferView pending, String type, long amount) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                insert into transfer (id, client_id, idempotency_key, request_hash, type, pending_id,
                    source_account_id, destination_account_id, amount, currency, created_at)
                values (:id, :client, :key, 'x', :type, :pending, :source, :destination, :amount, 'USD', :at)
                """)
                .param("id", id)
                .param("client", CLIENT)
                .param("key", UUID.randomUUID().toString())
                .param("type", type)
                .param("pending", pending.id())
                .param("source", pending.sourceAccountId())
                .param("destination", pending.destinationAccountId())
                .param("amount", amount)
                .param("at", OffsetDateTime.now(ZoneOffset.UTC))
                .update();
        return id;
    }

    private void insertPosting(UUID transfer, UUID account, long amount) {
        jdbc.sql("""
                insert into posting (id, transfer_id, account_id, amount, currency, created_at)
                values (nextval('posting_seq'), ?, ?, ?, 'USD', ?)
                """)
                .params(transfer, account, amount, OffsetDateTime.now(ZoneOffset.UTC))
                .update();
    }
}
