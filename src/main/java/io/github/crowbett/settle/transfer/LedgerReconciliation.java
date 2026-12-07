package io.github.crowbett.settle.transfer;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Proves that every account's cached balance equals the sum of its postings, the journal being the source of truth.
 * Balances and postings are read in one SQL statement, so in one snapshot; a transfer commits both together, so one in
 * flight can never show up as a false mismatch.
 *
 * <p>Runs on a schedule. The result is the {@value #MISMATCH_METRIC} gauge and the {@code reconciliation} health
 * component, which is DOWN while any account disagrees. The liveness and readiness groups leave it out, so a data
 * problem raises an alert without restarting or unrouting instances.
 */
@Component("reconciliation")
class LedgerReconciliation implements HealthIndicator {

    static final String MISMATCH_METRIC = "settle.reconciliation.mismatched.accounts";
    private static final int REPORTED_MISMATCHES = 100;
    private static final Logger log = LoggerFactory.getLogger(LedgerReconciliation.class);

    record Mismatch(UUID accountId, long balance, long posted) {}

    /** {@code mismatches} lists at most {@value #REPORTED_MISMATCHES} of the {@code mismatchedAccounts}. */
    record Result(Instant checkedAt, long mismatchedAccounts, List<Mismatch> mismatches) {}

    private final JdbcClient jdbc;
    private final Clock clock;
    private final AtomicReference<@Nullable Result> last = new AtomicReference<>();

    LedgerReconciliation(JdbcClient jdbc, Clock clock, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.clock = clock;
        Gauge.builder(MISMATCH_METRIC, this, LedgerReconciliation::mismatchedAccounts)
                .description("Accounts whose cached balance differs from the sum of their postings")
                .register(meters);
    }

    @Scheduled(fixedDelayString = "${settle.reconciliation.interval:PT5M}")
    Result reconcile() {
        Instant checkedAt = clock.instant();
        List<MismatchRow> rows = jdbc.sql("""
                        select a.id as account_id, a.balance, coalesce(p.posted, 0) as posted,
                               count(*) over () as mismatched_accounts
                        from account a
                        left join (select account_id, sum(amount)::bigint as posted from posting group by account_id) p
                            on p.account_id = a.id
                        where a.balance <> coalesce(p.posted, 0)
                        order by a.id
                        limit :limit
                        """)
                .param("limit", REPORTED_MISMATCHES)
                .query((rs, n) -> new MismatchRow(
                        new Mismatch(
                                rs.getObject("account_id", UUID.class), rs.getLong("balance"), rs.getLong("posted")),
                        rs.getLong("mismatched_accounts")))
                .list();
        long mismatchedAccounts = rows.isEmpty() ? 0 : rows.getFirst().total();
        Result result = new Result(
                checkedAt,
                mismatchedAccounts,
                rows.stream().map(MismatchRow::mismatch).toList());
        if (mismatchedAccounts > 0) {
            log.error(
                    "Ledger out of balance: {} accounts differ from their postings, e.g. {}",
                    mismatchedAccounts,
                    result.mismatches().getFirst());
        }
        last.set(result);
        return result;
    }

    @Override
    public Health health() {
        Result result = last.get();
        if (result == null) {
            return Health.unknown().withDetail("reason", "not yet run").build();
        }
        Health.Builder health = result.mismatchedAccounts() == 0 ? Health.up() : Health.down();
        return health.withDetail("checkedAt", result.checkedAt())
                .withDetail("mismatchedAccounts", result.mismatchedAccounts())
                .build();
    }

    private double mismatchedAccounts() {
        Result result = last.get();
        return result == null ? Double.NaN : result.mismatchedAccounts();
    }

    private record MismatchRow(Mismatch mismatch, long total) {}
}
