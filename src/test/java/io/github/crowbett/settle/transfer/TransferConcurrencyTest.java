package io.github.crowbett.settle.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.crowbett.settle.IntegrationTest;
import io.github.crowbett.settle.account.AccountKind;
import io.github.crowbett.settle.account.AccountService;
import io.github.crowbett.settle.account.InsufficientFundsException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
class TransferConcurrencyTest {

    private static final String CLIENT = "concurrency-test";
    private static final int CUSTOMERS = 10;
    private static final long OPENING_BALANCE = 1_000;
    private static final int TRANSFERS = 2_000;

    @Autowired
    TransferService transfers;

    @Autowired
    AccountService accounts;

    @Autowired
    JdbcClient jdbc;

    @Test
    void concurrentTransfersConserveMoneyAndNeverOverdraw() throws Exception {
        UUID treasury =
                accounts.open(CLIENT, "treasury", "USD", AccountKind.SYSTEM).id();
        List<UUID> customers = new ArrayList<>();
        for (int i = 0; i < CUSTOMERS; i++) {
            UUID customer = accounts.open(CLIENT, "customer " + i, "USD", AccountKind.CUSTOMER)
                    .id();
            transfers.create(CLIENT, key(), new CreateTransfer(treasury, customer, OPENING_BALANCE, "USD", null));
            customers.add(customer);
        }

        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < TRANSFERS; i++) {
            tasks.add(() -> {
                ThreadLocalRandom random = ThreadLocalRandom.current();
                int from = random.nextInt(CUSTOMERS);
                int to = (from + 1 + random.nextInt(CUSTOMERS - 1)) % CUSTOMERS;
                long amount = 1L + random.nextInt(200);
                try {
                    transfers.create(
                            CLIENT,
                            key(),
                            new CreateTransfer(customers.get(from), customers.get(to), amount, "USD", null));
                    return true;
                } catch (InsufficientFundsException e) {
                    return false;
                }
            });
        }
        long succeeded = 0;
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Future<Boolean> outcome : pool.invokeAll(tasks)) {
                if (outcome.get()) {
                    succeeded++;
                }
            }
        }

        List<UUID> all = new ArrayList<>(customers);
        all.add(treasury);
        long customerTotal = 0;
        for (UUID account : all) {
            long balance = accounts.get(account, CLIENT).balance();
            assertThat(balance).as("cached balance matches the journal").isEqualTo(postingSum(account));
            if (!account.equals(treasury)) {
                assertThat(balance).as("customer never overdrawn").isNotNegative();
                customerTotal += balance;
            }
        }
        assertThat(customerTotal).as("money is conserved").isEqualTo(CUSTOMERS * OPENING_BALANCE);
        assertThat(accounts.get(treasury, CLIENT).balance()).isEqualTo(-CUSTOMERS * OPENING_BALANCE);
        assertThat(transferCount(customers)).isEqualTo(succeeded + CUSTOMERS);
        assertThat(succeeded).as("most transfers should go through").isGreaterThan(TRANSFERS / 2);
    }

    @Test
    void racingRequestsWithOneKeyMoveMoneyOnce() throws InterruptedException, ExecutionException {
        UUID treasury =
                accounts.open(CLIENT, "treasury", "USD", AccountKind.SYSTEM).id();
        UUID alice = accounts.open(CLIENT, "alice", "USD", AccountKind.CUSTOMER).id();
        String key = key();
        CreateTransfer command = new CreateTransfer(treasury, alice, 500, "USD", "payout");

        List<Callable<TransferResult>> racers = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            racers.add(() -> transfers.create(CLIENT, key, command));
        }
        List<TransferResult> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Future<TransferResult> result : pool.invokeAll(racers)) {
                results.add(result.get());
            }
        }

        Set<UUID> ids = results.stream().map(r -> r.transfer().id()).collect(Collectors.toSet());
        assertThat(ids).hasSize(1);
        assertThat(results).filteredOn(r -> !r.replayed()).hasSize(1);
        assertThat(accounts.get(alice, CLIENT).balance()).isEqualTo(500);
    }

    /**
     * The same request racing itself from a wallet that holds exactly its amount. Every racer but the first must replay
     * the first's transfer: refusing one for insufficient funds would tell a client that retried a transfer which
     * succeeded that it failed.
     */
    @Test
    void racingRequestsWithOneKeyReplayEvenWhenTheFirstSpendsEverything() throws Exception {
        UUID treasury =
                accounts.open(CLIENT, "treasury", "USD", AccountKind.SYSTEM).id();
        for (int round = 0; round < 10; round++) {
            UUID alice =
                    accounts.open(CLIENT, "alice", "USD", AccountKind.CUSTOMER).id();
            UUID bob = accounts.open(CLIENT, "bob", "USD", AccountKind.CUSTOMER).id();
            transfers.create(CLIENT, key(), new CreateTransfer(treasury, alice, 500, "USD", null));
            String key = key();
            CreateTransfer command = round % 2 == 0
                    ? new CreateTransfer(alice, bob, 500, "USD", "all of it")
                    : CreateTransfer.pending(alice, bob, 500, "USD", "all of it", Duration.ofHours(1));

            List<TransferResult> results = raceAll(16, () -> transfers.create(CLIENT, key, command));

            assertThat(results.stream().map(r -> r.transfer().id()).distinct()).hasSize(1);
            assertThat(results).filteredOn(r -> !r.replayed()).hasSize(1);
            assertThat(accounts.get(alice, CLIENT).availableBalance()).isZero();
        }
    }

    /** Runs {@code count} copies of {@code call} at once, as near as threads allow; any exception fails the test. */
    static <T> List<T> raceAll(int count, Callable<T> call) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(count)) {
            for (int i = 0; i < count; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }

    private long postingSum(UUID account) {
        return jdbc.sql("select coalesce(sum(amount), 0) from posting where account_id = ?")
                .param(account)
                .query(Long.class)
                .single();
    }

    private long transferCount(List<UUID> customers) {
        return jdbc.sql("select count(*) from transfer where destination_account_id in (:ids)")
                .param("ids", customers)
                .query(Long.class)
                .single();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
