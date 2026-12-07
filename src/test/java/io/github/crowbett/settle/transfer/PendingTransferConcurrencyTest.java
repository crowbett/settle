package io.github.crowbett.settle.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.crowbett.settle.IntegrationTest;
import io.github.crowbett.settle.account.AccountKind;
import io.github.crowbett.settle.account.AccountService;
import io.github.crowbett.settle.account.AccountView;
import io.github.crowbett.settle.account.InsufficientFundsException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
class PendingTransferConcurrencyTest {

    private static final String CLIENT = "pending-concurrency-test";
    private static final Duration TIMEOUT = Duration.ofHours(1);

    @Autowired
    TransferService transfers;

    @Autowired
    AccountService accounts;

    @Autowired
    JdbcClient jdbc;

    enum Outcome {
        POSTED,
        VOIDED,
        LOST_RACE
    }

    @Test
    void aRacingPostAndVoidResolveEachPendingTransferOnce() throws Exception {
        int holds = 40;
        UUID treasury = open("treasury", AccountKind.SYSTEM);
        UUID alice = open("alice", AccountKind.CUSTOMER);
        UUID bob = open("bob", AccountKind.CUSTOMER);
        transfers.create(CLIENT, key(), new CreateTransfer(treasury, alice, holds * 100L, "USD", null));
        List<UUID> pending = new ArrayList<>();
        for (int i = 0; i < holds; i++) {
            pending.add(hold(alice, bob, 100).id());
        }

        List<Outcome> outcomes = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (UUID id : pending) {
                CountDownLatch start = new CountDownLatch(1);
                Future<Outcome> post = pool.submit(race(start, () -> transfers.post(CLIENT, key(), id, 60L)));
                Future<Outcome> voided = pool.submit(race(start, () -> transfers.voidPending(CLIENT, key(), id)));
                start.countDown();
                outcomes.add(post.get());
                outcomes.add(voided.get());
            }
        }

        long posts = outcomes.stream().filter(o -> o == Outcome.POSTED).count();
        long voids = outcomes.stream().filter(o -> o == Outcome.VOIDED).count();
        assertThat(outcomes).filteredOn(o -> o == Outcome.LOST_RACE).hasSize(holds);
        assertThat(posts + voids).isEqualTo(holds);
        assertThat(resolutions(pending))
                .as("one resolution per pending transfer")
                .isEqualTo(holds);
        assertThat(accounts.get(alice, CLIENT))
                .extracting(AccountView::balance, AccountView::pendingDebits)
                .containsExactly(holds * 100L - posts * 60, 0L);
        assertThat(accounts.get(bob, CLIENT))
                .extracting(AccountView::balance, AccountView::pendingCredits)
                .containsExactly(posts * 60, 0L);
    }

    @Test
    void concurrentHoldsResolutionsAndTransfersNeverOverdrawAnAccount() throws Exception {
        int customers = 8;
        long opening = 1_000;
        UUID treasury = open("treasury", AccountKind.SYSTEM);
        List<UUID> wallets = new ArrayList<>();
        for (int i = 0; i < customers; i++) {
            UUID wallet = open("customer " + i, AccountKind.CUSTOMER);
            transfers.create(CLIENT, key(), new CreateTransfer(treasury, wallet, opening, "USD", null));
            wallets.add(wallet);
        }
        List<Callable<List<TransferType>>> tasks = new ArrayList<>();
        for (int i = 0; i < 2_000; i++) {
            tasks.add(() -> randomOperations(wallets));
        }
        Map<TransferType, Long> succeeded = new EnumMap<>(TransferType.class);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Future<List<TransferType>> outcome : pool.invokeAll(tasks)) {
                outcome.get().forEach(type -> succeeded.merge(type, 1L, Long::sum));
            }
        }

        long total = 0;
        for (UUID wallet : wallets) {
            AccountView account = accounts.get(wallet, CLIENT);
            assertThat(account.availableBalance()).as("never overdrawn").isNotNegative();
            assertThat(account.balance()).as("balance matches the journal").isEqualTo(postingSum(wallet));
            assertThat(account.pendingDebits()).as("held out").isEqualTo(unresolved(wallet, "source_account_id"));
            assertThat(account.pendingCredits()).as("held in").isEqualTo(unresolved(wallet, "destination_account_id"));
            total += account.balance();
        }
        assertThat(total).as("money is conserved").isEqualTo(customers * opening);
        // Every kind of operation must have interleaved with the others many times for the checks above to mean much.
        assertThat(succeeded)
                .as("operations that went through")
                .containsOnlyKeys(TransferType.IMMEDIATE, TransferType.PENDING, TransferType.POST, TransferType.VOID)
                .allSatisfy((type, count) -> assertThat(count).as(type.name()).isGreaterThan(50));
    }

    /**
     * An immediate transfer, or a hold that the task then posts (in part, at a random amount), voids, or leaves open,
     * while the other tasks do the same between the same accounts. Returns the operations that went through; any of
     * them may be refused for insufficient funds.
     */
    private List<TransferType> randomOperations(List<UUID> wallets) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int from = random.nextInt(wallets.size());
        int to = (from + 1 + random.nextInt(wallets.size() - 1)) % wallets.size();
        long amount = 1L + random.nextInt(100);
        List<TransferType> done = new ArrayList<>();
        try {
            if (random.nextInt(10) < 4) {
                CreateTransfer command = new CreateTransfer(wallets.get(from), wallets.get(to), amount, "USD", null);
                done.add(transfers.create(CLIENT, key(), command).transfer().type());
                return done;
            }
            TransferView pending = hold(wallets.get(from), wallets.get(to), amount);
            done.add(pending.type());
            int resolution = random.nextInt(10);
            if (resolution < 6) {
                long posted = 1L + random.nextLong(pending.amount());
                done.add(transfers
                        .post(CLIENT, key(), pending.id(), posted)
                        .transfer()
                        .type());
            } else if (resolution < 9) {
                done.add(transfers
                        .voidPending(CLIENT, key(), pending.id())
                        .transfer()
                        .type());
            }
        } catch (InsufficientFundsException e) {
            // Refused, and nothing moved or was held.
        }
        return done;
    }

    /**
     * One post racing itself under one key. The first resolves the hold; every other must replay that post, not be
     * told the hold was already resolved, or a client retrying its own post would think someone else resolved it.
     */
    @Test
    void racingPostsWithOneKeyAllReplayTheFirst() throws Exception {
        UUID treasury = open("treasury", AccountKind.SYSTEM);
        for (int round = 0; round < 10; round++) {
            UUID alice = open("alice", AccountKind.CUSTOMER);
            UUID bob = open("bob", AccountKind.CUSTOMER);
            transfers.create(CLIENT, key(), new CreateTransfer(treasury, alice, 100, "USD", null));
            UUID pending = hold(alice, bob, 100).id();
            String key = key();

            List<TransferResult> results =
                    TransferConcurrencyTest.raceAll(8, () -> transfers.post(CLIENT, key, pending, 60L));

            assertThat(results.stream().map(r -> r.transfer().id()).distinct()).hasSize(1);
            assertThat(results).filteredOn(r -> !r.replayed()).hasSize(1);
            assertThat(accounts.get(bob, CLIENT).balance()).isEqualTo(60);
            assertThat(accounts.get(alice, CLIENT).balance()).isEqualTo(40);
        }
    }

    private static Callable<Outcome> race(CountDownLatch start, Callable<TransferResult> resolution) {
        return () -> {
            start.await();
            try {
                return resolution.call().transfer().type() == TransferType.POST ? Outcome.POSTED : Outcome.VOIDED;
            } catch (PendingTransferResolvedException e) {
                return Outcome.LOST_RACE;
            }
        };
    }

    private TransferView hold(UUID from, UUID to, long amount) {
        return transfers
                .create(CLIENT, key(), CreateTransfer.pending(from, to, amount, "USD", null, TIMEOUT))
                .transfer();
    }

    private UUID open(String name, AccountKind kind) {
        return accounts.open(CLIENT, name, "USD", kind).id();
    }

    private long resolutions(List<UUID> pending) {
        return jdbc.sql("select count(*) from transfer where pending_id in (:ids)")
                .param("ids", pending)
                .query(Long.class)
                .single();
    }

    private long postingSum(UUID account) {
        return jdbc.sql("select coalesce(sum(amount), 0) from posting where account_id = ?")
                .param(account)
                .query(Long.class)
                .single();
    }

    /** The sum of the account's pending transfers on {@code side} that nothing has resolved yet. */
    private long unresolved(UUID account, String side) {
        return jdbc.sql("""
                        select coalesce(sum(p.amount), 0) from transfer p
                        where p.type = 'PENDING' and p.%s = :account
                          and not exists (select 1 from transfer r where r.pending_id = p.id)
                        """.formatted(side))
                .param("account", account)
                .query(Long.class)
                .single();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
