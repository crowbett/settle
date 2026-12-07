package io.github.crowbett.settle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;

import java.util.List;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

/** Registers fresh OAuth2 clients and gets real tokens for them from the embedded authorization server. */
@TestComponent
public class ApiClients {

    private final MockMvcTester mvc;
    private final RegisteredClientRepository clients;
    private final JsonMapper json;

    ApiClients(MockMvcTester mvc, RegisteredClientRepository clients, JsonMapper json) {
        this.mvc = mvc;
        this.clients = clients;
        this.json = json;
    }

    /** A new client holding every scope, including {@code admin}. */
    public ApiClient registerWithAllScopes() {
        return register("accounts:read", "accounts:write", "transfers:write", "admin");
    }

    /** A new client, unknown to every other test, holding a token for exactly {@code scopes}. */
    public ApiClient register(String... scopes) {
        String id = "client-" + UUID.randomUUID();
        String secret = UUID.randomUUID().toString();
        clients.save(RegisteredClient.withId(id)
                .clientId(id)
                .clientName(id)
                .clientSecret("{noop}" + secret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .scopes(granted -> granted.addAll(List.of(scopes)))
                .build());
        return new ApiClient(id, token(id, secret, scopes), mvc);
    }

    public String token(String clientId, String secret, String... scopes) {
        MvcTestResult result = mvc.post()
                .uri("/oauth2/token")
                .with(httpBasic(clientId, secret))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("grant_type", "client_credentials")
                .param("scope", String.join(" ", scopes))
                .exchange();
        assertThat(result).hasStatusOk();
        return json.readTree(result.getResponse().getContentAsByteArray())
                .get("access_token")
                .asString();
    }
}
