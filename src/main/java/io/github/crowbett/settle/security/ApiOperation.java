package io.github.crowbett.settle.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Optional;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * The whole API surface in one table: each operation's route, the scope a token needs to call it, and the name the
 * audit trail records it under. The API filter chain is built from this table, so scopes are checked before a request
 * body is even read, and a request that matches no entry is denied.
 */
enum ApiOperation {
    OPEN_ACCOUNT(HttpMethod.POST, "/api/v1/accounts", "accounts:write", "account.open"),
    GET_ACCOUNT(HttpMethod.GET, "/api/v1/accounts/{id}", "accounts:read", "account.read"),
    GET_STATEMENT(HttpMethod.GET, "/api/v1/accounts/{id}/postings", "accounts:read", "statement.read"),
    CREATE_TRANSFER(HttpMethod.POST, "/api/v1/transfers", "transfers:write", "transfer.create"),
    POST_PENDING_TRANSFER(HttpMethod.POST, "/api/v1/transfers/{id}/post", "transfers:write", "transfer.post"),
    VOID_PENDING_TRANSFER(HttpMethod.POST, "/api/v1/transfers/{id}/void", "transfers:write", "transfer.void"),
    GET_TRANSFER(HttpMethod.GET, "/api/v1/transfers/{id}", "accounts:read", "transfer.read"),
    GET_DAILY_VOLUME(HttpMethod.GET, "/api/v1/reports/daily-volume", "admin", "report.daily-volume");

    @SuppressWarnings("ImmutableEnumChecker") // PathPatternRequestMatcher is final and immutable, just not annotated
    private final RequestMatcher matcher;

    private final String scope;
    private final String auditName;

    ApiOperation(HttpMethod method, String pattern, String scope, String auditName) {
        this.matcher = PathPatternRequestMatcher.withDefaults().matcher(method, pattern);
        this.scope = scope;
        this.auditName = auditName;
    }

    RequestMatcher matcher() {
        return matcher;
    }

    /** The authority Spring Security derives from the token's {@code scope} claim. */
    String authority() {
        return "SCOPE_" + scope;
    }

    String auditName() {
        return auditName;
    }

    static Optional<ApiOperation> of(HttpServletRequest request) {
        return Arrays.stream(values()).filter(op -> op.matcher.matches(request)).findFirst();
    }
}
