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
 * Proves that every account's cached balance equals the sum of its postings, and its pending debits and credits the
 * amounts of its unresolved pending transfers, the journal being the source of truth. Accounts and journal are read in
 * one SQL statement, so in one snapshot; a transfer commits both together, so one in flight can never show up as a
 * false mismatch.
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

    /**
     * An account whose cached totals disagree with the journal: {@code balance} against the sum of its postings, and
     * {@code pendingDebits} and {@code pendingCredits} against the amounts of its unresolved pending transfers out and
     * in ({@code heldDebits}, {@code heldCredits}).
     */
    record Mismatch(
            UUID accountId,
            long balance,
            long posted,
            long pendingDebits,
            long heldDebits,
            long pendingCredits,
            long heldCredits) {}

    /** {@code mismatches} lists at most {@value #REPORTED_MISMATCHES} of the {@code mismatchedAccounts}. */
    record Result(Instant checkedAt, long mismatchedAccounts, List<Mismatch> mismatches) {}

    private final JdbcClient jdbc;
    private final Clock clock;
    private final AtomicReference<@Nullable Result> last = new AtomicReference<>();

    LedgerReconciliation(JdbcClient jdbc, Clock clock, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.clock = clock;
        Gauge.builder(MISMATCH_METRIC, this, LedgerReconciliation::mismatchedAccounts)
                .description("Accounts whose cached balance or pending totals differ from their journal")
                .register(meters);
    }

    @Scheduled(fixedDelayString = "${settle.reconciliation.interval:PT5M}")
    Result reconcile() {
        Instant checkedAt = clock.instant();
        List<MismatchRow> rows = jdbc.sql("""
                        with unresolved as (
                            select t.source_account_id, t.destination_account_id, t.amount
                            from transfer t
                            where t.type = 'PENDING'
                              and not exists (select 1 from transfer r where r.pending_id = t.id)
                        ),
                        held_debits as (
                            select source_account_id as account_id, sum(amount)::bigint as held
                            from unresolved group by source_account_id
                        ),
                        held_credits as (
                            select destination_account_id as account_id, sum(amount)::bigint as held
                            from unresolved group by destination_account_id
                        )
                        select a.id as account_id, a.balance, coalesce(p.posted, 0) as posted,
                               a.pending_debits, coalesce(d.held, 0) as held_debits,
                               a.pending_credits, coalesce(c.held, 0) as held_credits,
                               count(*) over () as mismatched_accounts
                        from account a
                        left join (select account_id, sum(amount)::bigint as posted from posting group by account_id) p
                            on p.account_id = a.id
                        left join held_debits d on d.account_id = a.id
                        left join held_credits c on c.account_id = a.id
                        where a.balance <> coalesce(p.posted, 0)
                           or a.pending_debits <> coalesce(d.held, 0)
                           or a.pending_credits <> coalesce(c.held, 0)
                        order by a.id
                        limit :limit
                        """)
                .param("limit", REPORTED_MISMATCHES)
                .query((rs, n) -> new MismatchRow(
                        new Mismatch(
                                rs.getObject("account_id", UUID.class),
                                rs.getLong("balance"),
                                rs.getLong("posted"),
                                rs.getLong("pending_debits"),
                                rs.getLong("held_debits"),
                                rs.getLong("pending_credits"),
                                rs.getLong("held_credits")),
                        rs.getLong("mismatched_accounts")))
                .list();
        long mismatchedAccounts = rows.isEmpty() ? 0 : rows.getFirst().total();
        Result result = new Result(
                checkedAt,
                mismatchedAccounts,
                rows.stream().map(MismatchRow::mismatch).toList());
        if (mismatchedAccounts > 0) {
            log.error(
                    "Ledger out of balance: {} accounts differ from their journal, e.g. {}",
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
