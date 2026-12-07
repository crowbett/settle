package io.github.crowbett.settle.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.crowbett.settle.IntegrationTest;
import io.github.crowbett.settle.account.AccountKind;
import io.github.crowbett.settle.account.AccountService;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
                            insert into transfer (id, client_id, idempotency_key, request_hash, source_account_id,
                                destination_account_id, amount, currency, created_at)
                            values (?, 'schema-test', ?, 'x', ?, ?, 10, 'USD', ?)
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

        assertThatThrownBy(() -> jdbc.sql("update account set balance = -1 where id = ?")
                        .param(alice)
                        .update())
                .hasStackTraceContaining("customer_balance_non_negative");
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

    private void insertPosting(UUID transfer, UUID account, long amount) {
        jdbc.sql("""
                insert into posting (id, transfer_id, account_id, amount, currency, created_at)
                values (nextval('posting_seq'), ?, ?, ?, 'USD', ?)
                """)
                .params(transfer, account, amount, OffsetDateTime.now(ZoneOffset.UTC))
                .update();
    }
}
