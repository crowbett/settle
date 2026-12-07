package io.github.crowbett.settle.security;

import io.github.crowbett.settle.audit.AuditEvent;
import io.github.crowbett.settle.audit.AuditOutcome;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.http.converter.OAuth2ErrorHttpMessageConverter;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.stereotype.Component;

/**
 * Audits refused token requests (bad client credentials, scopes the client was never granted) as denials, then
 * answers exactly as the authorization server would: 401 for {@code invalid_client}, 400 otherwise (RFC 6749 section
 * 5.2), with only the error code in the body.
 */
@Component
class TokenRequestAuditor implements AuthenticationFailureHandler {

    static final String ACTION = "token.issue";

    /** The token endpoint clears the security context before reporting an error, so the client id is kept here. */
    private static final String CLIENT_ID = TokenRequestAuditor.class.getName() + ".clientId";

    private final HttpMessageConverter<OAuth2Error> errorConverter = new OAuth2ErrorHttpMessageConverter();
    private final RejectionAuditor auditor;

    TokenRequestAuditor(RejectionAuditor auditor) {
        this.auditor = auditor;
    }

    /** Does what the client authentication filter does by default, and remembers who authenticated. */
    void onClientAuthenticated(HttpServletRequest request, HttpServletResponse response, Authentication client) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(client);
        SecurityContextHolder.setContext(context);
        request.setAttribute(CLIENT_ID, client.getName());
    }

    @Override
    public void onAuthenticationFailure(
            HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
            throws IOException {
        String code = exception instanceof OAuth2AuthenticationException oauth2
                ? oauth2.getError().getErrorCode()
                : OAuth2ErrorCodes.INVALID_REQUEST;
        String actor = request.getAttribute(CLIENT_ID) instanceof String clientId ? clientId : AuditEvent.ANONYMOUS;
        auditor.record(request, actor, ACTION, AuditOutcome.DENIED, code);

        ServletServerHttpResponse httpResponse = new ServletServerHttpResponse(response);
        httpResponse.setStatusCode(
                OAuth2ErrorCodes.INVALID_CLIENT.equals(code) ? HttpStatus.UNAUTHORIZED : HttpStatus.BAD_REQUEST);
        errorConverter.write(new OAuth2Error(code), null, httpResponse);
    }
}
