package io.github.crowbett.settle.audit;

import io.github.crowbett.settle.shared.RequestIdFilter;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditLog {

    private static final int MAX_RESOURCE = 255;

    private final JdbcClient jdbc;
    private final Clock clock;

    AuditLog(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Records a change inside the transaction making it: if either the change or this insert fails, both roll back.
     * Refuses to run without a transaction, so a change cannot be audited separately by mistake.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(AuditEvent event) {
        insert(event);
    }

    /** Records a denied or failed request in a transaction of its own, since the request's work did not commit. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordRejection(AuditEvent event) {
        insert(event);
    }

    private void insert(AuditEvent event) {
        jdbc.sql("""
                insert into audit_event (occurred_at, actor, action, resource, outcome, detail, request_id)
                values (:occurredAt, :actor, :action, :resource, :outcome, :detail, :requestId)
                """)
                .param("occurredAt", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                .param("actor", event.actor())
                .param("action", event.action())
                .param("resource", truncate(event.resource()))
                .param("outcome", event.outcome().name())
                .param("detail", event.detail())
                .param("requestId", MDC.get(RequestIdFilter.MDC_KEY))
                .update();
    }

    private static String truncate(String value) {
        return value.length() <= MAX_RESOURCE ? value : value.substring(0, MAX_RESOURCE);
    }
}
