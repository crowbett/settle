package io.github.crowbett.settle.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.crowbett.settle.IntegrationTest;
import io.github.crowbett.settle.account.AccountKind;
import io.github.crowbett.settle.account.AccountService;
import io.github.crowbett.settle.account.InsufficientFundsException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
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
