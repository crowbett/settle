package io.github.crowbett.settle.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import io.github.crowbett.settle.ApiClient;
import io.github.crowbett.settle.ApiClients;
import io.github.crowbett.settle.IntegrationTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@IntegrationTest
class SecurityTest {

    private static final String OPEN_CUSTOMER = """
            {"name": "test", "currency": "USD", "kind": "CUSTOMER"}
            """;

    @Autowired
    MockMvcTester mvc;

    @Autowired
    ApiClients clients;

    @Autowired
    JWKSource<SecurityContext> signingKeys;

    @Autowired
    AuthorizationServerSettings settings;

    @Test
    void requestsWithoutATokenAreUnauthorized() {
        MvcTestResult result = mvc.post()
                .uri("/api/v1/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content(OPEN_CUSTOMER)
                .exchange();

        assertProblem(result, 401, "unauthenticated");
        assertThat(result).headers().containsHeader(HttpHeaders.WWW_AUTHENTICATE);
    }

    @Test
    void malformedTokensAreUnauthorized() {
        assertProblem(withToken("not-a-jwt"), 401, "unauthenticated");
    }

    @Test
    void tokensSignedWithAnotherKeyAreUnauthorized() throws JOSEException {
        var foreignKey = new RSAKeyGenerator(2048).generate();
        var forger = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(foreignKey)));

        assertProblem(withToken(sign(forger, issuer(), Instant.now().plusSeconds(300))), 401, "unauthenticated");
    }

    @Test
    void tokensFromAnotherIssuerAreUnauthorized() {
        String token = sign(
                new NimbusJwtEncoder(signingKeys),
                "https://issuer.example",
                Instant.now().plusSeconds(300));

        assertProblem(withToken(token), 401, "unauthenticated");
    }

    @Test
    void expiredTokensAreUnauthorized() {
        String token =
                sign(new NimbusJwtEncoder(signingKeys), issuer(), Instant.now().minusSeconds(300));

        assertProblem(withToken(token), 401, "unauthenticated");
    }

    @Test
    void aValidTokenWithTheRightScopeIsAccepted() {
        String token =
                sign(new NimbusJwtEncoder(signingKeys), issuer(), Instant.now().plusSeconds(300));

        assertThat(withToken(token)).hasStatus(201);
    }

    @Test
    void missingScopesAreForbidden() {
        ApiClient reader = clients.register("accounts:read");

        assertProblem(
                reader.post("/api/v1/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OPEN_CUSTOMER)
                        .exchange(),
                403,
                "access-denied");
        assertProblem(
                reader.post("/api/v1/transfers")
                        .header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")
                        .exchange(),
                403,
                "access-denied");
    }

    @Test
    void routesMissingFromTheOperationTableAreDeniedEvenWithEveryScope() {
        ApiClient admin = clients.registerWithAllScopes();

        assertProblem(admin.get("/api/v1/unmapped").exchange(), 403, "access-denied");
        assertProblem(
                admin.mvc()
                        .delete()
                        .uri("/api/v1/accounts/{id}", "x")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.token())
                        .exchange(),
                403,
                "access-denied");
    }

    @Test
    void onlyAdminsAndSystemAccountClientsOpenSystemAccounts() {
        String system = """
                {"name": "treasury", "currency": "USD", "kind": "SYSTEM"}
                """;
        ApiClient customer = clients.register("accounts:write");
        ApiClient admin = clients.register("accounts:write", "admin");
        ApiClient gateway = clients.register("accounts:write", "accounts:system");

        assertProblem(
                customer.post("/api/v1/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(system)
                        .exchange(),
                403,
                "access-denied");
        assertThat(admin.post("/api/v1/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(system))
                .hasStatus(201);
        assertThat(gateway.post("/api/v1/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(system))
                .hasStatus(201);
    }

    @Test
    void theSystemAccountsScopeGrantsNothingElseAdminDoes() {
        ApiClient gateway = clients.register("accounts:read", "accounts:write", "transfers:write", "accounts:system");

        assertProblem(gateway.get("/api/v1/reports/daily-volume").exchange(), 403, "access-denied");
    }

    @Test
    void clientsCannotObtainScopesTheyWereNotGranted() {
        assertThat(mvc.post()
                        .uri("/oauth2/token")
                        .with(httpBasic("seeded-client", "seeded-secret"))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("grant_type", "client_credentials")
                        .param("scope", "admin"))
                .hasStatus(400)
                .bodyJson()
                .extractingPath("$.error")
                .isEqualTo("invalid_scope");
    }

    @Test
    void configuredClientsAreRegisteredAtStartup() {
        assertThat(clients.token("seeded-client", "seeded-secret", "accounts:read"))
                .isNotBlank();
    }

    @Test
    void everythingOutsideTheApiAndPublicEndpointsIsDenied() {
        assertThat(mvc.get().uri("/actuator/health")).hasStatusOk();
        assertThat(mvc.get().uri("/v3/api-docs"))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.components.securitySchemes.client-credentials.flows.clientCredentials.tokenUrl")
                .isEqualTo("/oauth2/token");
        assertThat(mvc.get().uri("/actuator/modulith")).hasStatus(401);
    }

    @Test
    void metricsAreScrapedWithTheMetricsScopeOnly() {
        assertThat(mvc.get().uri("/actuator/prometheus")).hasStatus(401);
        assertThat(clients.registerWithAllScopes().get("/actuator/prometheus")).hasStatus(403);

        assertThat(clients.register("metrics:read").get("/actuator/prometheus"))
                .hasStatusOk()
                .bodyText()
                .contains("http_server_requests_seconds_count", "settle_reconciliation_mismatched_accounts");
    }

    private MvcTestResult withToken(String token) {
        return mvc.post()
                .uri("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(OPEN_CUSTOMER)
                .exchange();
    }

    private String issuer() {
        return String.valueOf(settings.getIssuer());
    }

    private static String sign(NimbusJwtEncoder encoder, String issuer, Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject("forged-client")
                .issuedAt(expiresAt.minusSeconds(600))
                .expiresAt(expiresAt)
                .claim("scope", List.of("accounts:write"))
                .build();
        return encoder.encode(JwtEncoderParameters.from(
                        JwsHeader.with(SignatureAlgorithm.RS256).build(), claims))
                .getTokenValue();
    }

    private static void assertProblem(MvcTestResult result, int status, String type) {
        assertThat(result)
                .hasStatus(status)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.type")
                .isEqualTo("/problems/" + type);
    }
}
