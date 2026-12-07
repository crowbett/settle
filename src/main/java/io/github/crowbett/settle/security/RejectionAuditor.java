package io.github.crowbett.settle.security;

import io.github.crowbett.settle.audit.AuditEvent;
import io.github.crowbett.settle.audit.AuditLog;
import io.github.crowbett.settle.audit.AuditOutcome;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Records denied and failed requests at the edge, where the request, the caller and the outcome are all known. */
@Component
class RejectionAuditor {

    static final String UNMAPPED = "unmapped";

    private static final Logger log = LoggerFactory.getLogger(RejectionAuditor.class);

    private final AuditLog audit;

    RejectionAuditor(AuditLog audit) {
        this.audit = audit;
    }

    void record(HttpServletRequest request, AuditOutcome outcome, String detail) {
        String action = ApiOperation.of(request).map(ApiOperation::auditName).orElse(UNMAPPED);
        record(request, action, outcome, detail);
    }

    /**
     * Never throws: the response is already decided, and a failure to audit must not turn it into a 500. It is logged
     * at error level instead, for alerting.
     */
    void record(HttpServletRequest request, String action, AuditOutcome outcome, String detail) {
        record(request, actor(), action, outcome, detail);
    }

    void record(HttpServletRequest request, String actor, String action, AuditOutcome outcome, String detail) {
        AuditEvent event = new AuditEvent(actor, action, request.getRequestURI(), outcome, detail);
        try {
            audit.recordRejection(event);
        } catch (DataAccessException e) {
            log.error("Could not record audit event {}", event, e);
        }
    }

    private static String actor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return AuditEvent.ANONYMOUS;
        }
        return authentication.getName();
    }
}
