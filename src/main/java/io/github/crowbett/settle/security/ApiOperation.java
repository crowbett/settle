package io.github.crowbett.settle.security;

import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * The whole API surface in one table: each operation's route and the scope a token needs to call it. The API filter
 * chain is built from this table, so scopes are checked before a request body is even read, and a request that matches
 * no entry is denied.
 */
enum ApiOperation {
    OPEN_ACCOUNT(HttpMethod.POST, "/api/v1/accounts", "accounts:write"),
    GET_ACCOUNT(HttpMethod.GET, "/api/v1/accounts/{id}", "accounts:read"),
    GET_STATEMENT(HttpMethod.GET, "/api/v1/accounts/{id}/postings", "accounts:read"),
    CREATE_TRANSFER(HttpMethod.POST, "/api/v1/transfers", "transfers:write"),
    GET_TRANSFER(HttpMethod.GET, "/api/v1/transfers/{id}", "accounts:read");

    @SuppressWarnings("ImmutableEnumChecker") // PathPatternRequestMatcher is final and immutable, just not annotated
    private final RequestMatcher matcher;

    private final String scope;

    ApiOperation(HttpMethod method, String pattern, String scope) {
        this.matcher = PathPatternRequestMatcher.withDefaults().matcher(method, pattern);
        this.scope = scope;
    }

    RequestMatcher matcher() {
        return matcher;
    }

    /** The authority Spring Security derives from the token's {@code scope} claim. */
    String authority() {
        return "SCOPE_" + scope;
    }
}
