package io.github.crowbett.settle.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.crowbett.settle.IntegrationTest;
import io.github.crowbett.settle.account.AccountKind;
import io.github.crowbett.settle.account.AccountService;
import io.github.crowbett.settle.account.InsufficientFundsException;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.contributor.Status;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Reconciliation catches a balance that drifts from the journal, and never cries wolf while transfers run. */
@IntegrationTest
class LedgerReconciliationTest {

    private static final String CLIENT = "reconciliation-test";

    @Autowired
    LedgerReconciliation reconciliation;

    @Autowired
    AccountService accounts;

    @Autowired
    TransferService transfers;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MeterRegistry meters;

    @Test
    void aBalanceThatDisagreesWithItsPostingsIsReported() {
        UUID treasury =
                accounts.open(CLIENT, "treasury", "USD", AccountKind.SYSTEM).id();
        UUID alice = accounts.open(CLIENT, "alice", "USD", AccountKind.CUSTOMER).id();
        pay(treasury, alice, 10);

        corruptBalance(alice, 1);
        try {
            LedgerReconciliation.Result result = reconciliation.reconcile();

            assertThat(result.mismatches())
                    .containsExactly(new LedgerReconciliation.Mismatch(alice, 11, 10, 0, 0, 0, 0));
            assertThat(result.mismatchedAccounts()).isEqualTo(1);
            assertThat(reconciliation.health().getStatus()).isEqualTo(Status.DOWN);
            assertThat(meters.get(LedgerReconciliation.MISMATCH_METRIC).gauge().value())
                    .isEqualTo(1);
        } finally {
            corruptBalance(alice, -1);
        }

        assertThat(reconciliation.reconcile().mismatchedAccounts()).isZero();
        assertThat(reconciliation.health().getStatus()).isEqualTo(Status.UP);
        assertThat(meters.get(LedgerReconciliation.MISMATCH_METRIC).gauge().value())
                .isZero();
    }

    @Test
    void pendingTotalsThatDisagreeWithUnresolvedPendingTransfersAreReported() {
        UUID treasury =
                accounts.open(CLIENT, "treasury", "USD", AccountKind.SYSTEM).id();
        UUID alice = accounts.open(CLIENT, "alice", "USD", AccountKind.CUSTOMER).id();
        UUID bob = accounts.open(CLIENT, "bob", "USD", AccountKind.CUSTOMER).id();
        pay(treasury, alice, 1_000);
        hold(alice, bob, 600);
        TransferView resolved = hold(alice, bob, 50);
        transfers.voidPending(CLIENT, UUID.randomUUID().toString(), resolved.id());

        corruptPending(bob, 1);
        try {
            assertThat(reconciliation.reconcile().mismatches())
                    .containsExactly(new LedgerReconciliation.Mismatch(bob, 0, 0, 0, 0, 601, 600));
        } finally {
            corruptPending(bob, -1);
        }

        assertThat(reconciliation.reconcile().mismatchedAccounts()).isZero();
    }

    @Test
    void transfersInFlightAreNeverReportedAsMismatches() {
        UUID treasury =
                accounts.open(CLIENT, "treasury", "USD", AccountKind.SYSTEM).id();
        List<UUID> customers = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            UUID customer = accounts.open(CLIENT, "customer " + i, "USD", AccountKind.CUSTOMER)
                    .id();
            pay(treasury, customer, 1_000);
            customers.add(customer);
        }

        List<Long> mismatchesSeen = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            CompletableFuture<Void> traffic = CompletableFuture.allOf(IntStream.range(0, 1_000)
                    .mapToObj(i -> CompletableFuture.runAsync(() -> randomTransfer(customers), pool))
                    .toArray(CompletableFuture[]::new));
            while (!traffic.isDone()) {
                mismatchesSeen.add(reconciliation.reconcile().mismatchedAccounts());
            }
            traffic.join();
        }

        assertThat(mismatchesSeen).as("reconciliations during traffic").hasSizeGreaterThan(2);
        assertThat(mismatchesSeen).containsOnly(0L);
    }

    /** An immediate transfer, or a hold that is then posted in part or voided. */
    private void randomTransfer(List<UUID> customers) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int from = random.nextInt(customers.size());
        int to = (from + 1 + random.nextInt(customers.size() - 1)) % customers.size();
        long amount = 1L + random.nextInt(100);
        try {
            if (random.nextBoolean()) {
                pay(customers.get(from), customers.get(to), amount);
                return;
            }
            TransferView pending = hold(customers.get(from), customers.get(to), amount);
            if (random.nextBoolean()) {
                transfers.post(CLIENT, UUID.randomUUID().toString(), pending.id(), 1L + random.nextLong(amount));
            } else {
                transfers.voidPending(CLIENT, UUID.randomUUID().toString(), pending.id());
            }
        } catch (InsufficientFundsException e) {
            // Expected now and then; the transfer is refused and nothing moves.
        }
    }

    private TransferView hold(UUID from, UUID to, long amount) {
        return transfers
                .create(
                        CLIENT,
                        UUID.randomUUID().toString(),
                        CreateTransfer.pending(from, to, amount, "USD", null, Duration.ofHours(1)))
                .transfer();
    }

    private void corruptPending(UUID account, long delta) {
        jdbc.sql("update account set pending_credits = pending_credits + :delta where id = :id")
                .param("delta", delta)
                .param("id", account)
                .update();
    }

    private void pay(UUID from, UUID to, long amount) {
        transfers.create(CLIENT, UUID.randomUUID().toString(), new CreateTransfer(from, to, amount, "USD", null));
    }

    private void corruptBalance(UUID account, long delta) {
        jdbc.sql("update account set balance = balance + :delta where id = :id")
                .param("delta", delta)
                .param("id", account)
                .update();
    }
}
