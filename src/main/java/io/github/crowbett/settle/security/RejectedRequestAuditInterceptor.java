package io.github.crowbett.settle.security;

import io.github.crowbett.settle.audit.AuditOutcome;
import io.github.crowbett.settle.shared.DomainException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.webmvc.error.ErrorAttributes;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Audits API requests that reached a controller but did not succeed. A 403, or a 404 that hides someone else's
 * resource, is a denial; any other error is a failure. Successful changes are audited by the services themselves.
 */
@Component
class RejectedRequestAuditInterceptor implements HandlerInterceptor {

    private final RejectionAuditor auditor;
    private final ErrorAttributes errors;

    RejectedRequestAuditInterceptor(RejectionAuditor auditor, ErrorAttributes errors) {
        this.auditor = auditor;
        this.errors = errors;
    }

    @Override
    public void afterCompletion(
            HttpServletRequest request, HttpServletResponse response, Object handler, @Nullable Exception ex) {
        int status = ex == null ? response.getStatus() : HttpStatus.INTERNAL_SERVER_ERROR.value();
        if (status < 400) {
            return;
        }
        Throwable error = ex != null ? ex : errors.getError(new ServletWebRequest(request));
        boolean denied = status == HttpStatus.FORBIDDEN.value()
                || (error instanceof DomainException domain && domain.concealsDenial());
        String detail =
                error instanceof DomainException domain ? domain.type().uri().toString() : "HTTP " + status;
        auditor.record(request, denied ? AuditOutcome.DENIED : AuditOutcome.FAILED, detail);
    }
}
