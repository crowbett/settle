package io.github.crowbett.settle.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;

import io.github.crowbett.settle.ApiClient;
import io.github.crowbett.settle.ApiClients;
import io.github.crowbett.settle.IntegrationTest;
import io.github.crowbett.settle.shared.RequestIdFilter;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
class AuditTrailTest {

    @Autowired
    ApiClients clients;

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    AuditLog audit;

    @Autowired
    TransactionTemplate tx;

    record Row(String actor, String action, String resource, String outcome, String detail) {}

    @Test
    void changesAreRecordedWithTheirActorAndRequestId() {
        ApiClient client = clients.registerWithAllScopes();

        String openId = requestId();
        UUID treasury = id(exchange(openAccount(client, "SYSTEM"), openId));
        UUID alice = id(exchange(openAccount(client, "CUSTOMER"), requestId()));
        String transferId = requestId();
        UUID transfer = id(exchange(transfer(client, treasury, alice, 100), transferId));

        assertThat(rows(openId))
                .containsExactly(new Row(client.id(), "account.open", "account/" + treasury, "SUCCESS", null));
        assertThat(rows(transferId))
                .containsExactly(new Row(client.id(), "transfer.create", "transfer/" + transfer, "SUCCESS", null));
    }

    @Test
    void aBusinessRuleFailureIsRecordedAndLeavesNoSuccessRow() {
        ApiClient client = clients.registerWithAllScopes();
        UUID alice = id(exchange(openAccount(client, "CUSTOMER"), requestId()));
        UUID bob = id(exchange(openAccount(client, "CUSTOMER"), requestId()));

        String id = requestId();
        assertThat(exchange(transfer(client, alice, bob, 1), id)).hasStatus(422);

        assertThat(rows(id))
                .containsExactly(new Row(
                        client.id(), "transfer.create", "/api/v1/transfers", "FAILED", "/problems/insufficient-funds"));
    }

    @Test
    void requestsWithoutAValidTokenAreRecordedAsAnonymousDenials() {
        String id = requestId();
        assertThat(mvc.get().uri("/api/v1/accounts/{id}", UUID.randomUUID()).header(RequestIdFilter.HEADER, id))
                .hasStatus(401);

        assertThat(rows(id))
                .extracting(Row::actor, Row::action, Row::outcome, Row::detail)
                .containsExactly(tuple("anonymous", "account.read", "DENIED", "/problems/unauthenticated"));
    }

    @Test
    void missingScopesAreRecordedAsDenials() {
        ApiClient reader = clients.register("accounts:read");

        String id = requestId();
        assertThat(exchange(transfer(reader, UUID.randomUUID(), UUID.randomUUID(), 1), id))
                .hasStatus(403);

        assertThat(rows(id))
                .extracting(Row::actor, Row::action, Row::outcome, Row::detail)
                .containsExactly(tuple(reader.id(), "transfer.create", "DENIED", "/problems/access-denied"));
    }

    @Test
    void reachingForAnotherClientsAccountIsADenialEvenThoughTheResponseIsA404() {
        ApiClient owner = clients.registerWithAllScopes();
        ApiClient other = clients.registerWithAllScopes();
        UUID alice = id(exchange(openAccount(owner, "CUSTOMER"), requestId()));

        String theirs = requestId();
        String missing = requestId();
        assertThat(exchange(other.get("/api/v1/accounts/{id}", alice), theirs)).hasStatus(404);
        assertThat(exchange(other.get("/api/v1/accounts/{id}", UUID.randomUUID()), missing))
                .hasStatus(404);

        assertThat(rows(theirs))
                .extracting(Row::actor, Row::action, Row::outcome, Row::detail)
                .containsExactly(tuple(other.id(), "account.read", "DENIED", "/problems/account-not-found"));
        assertThat(rows(missing)).extracting(Row::outcome).containsExactly("FAILED");
    }

    @Test
    void refusedTokenRequestsAreRecordedAsDenials() {
        String badSecret = requestId();
        assertThat(mvc.post()
                        .uri("/oauth2/token")
                        .header(RequestIdFilter.HEADER, badSecret)
                        .with(httpBasic("seeded-client", "wrong-secret"))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("grant_type", "client_credentials"))
                .hasStatus(401);
        String escalation = requestId();
        assertThat(mvc.post()
                        .uri("/oauth2/token")
                        .header(RequestIdFilter.HEADER, escalation)
                        .with(httpBasic("seeded-client", "seeded-secret"))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("grant_type", "client_credentials")
                        .param("scope", "admin"))
                .hasStatus(400);

        assertThat(rows(badSecret))
                .extracting(Row::actor, Row::action, Row::outcome, Row::detail)
                .containsExactly(tuple("anonymous", "token.issue", "DENIED", "invalid_client"));
        assertThat(rows(escalation))
                .extracting(Row::actor, Row::action, Row::outcome, Row::detail)
                .containsExactly(tuple("seeded-client", "token.issue", "DENIED", "invalid_scope"));
    }

    @Test
    void aChangeAndItsRecordCommitOrRollBackTogether() {
        String resource = "test/" + UUID.randomUUID();

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    audit.record(AuditEvent.success("audit-test", "test.change", resource));
                    throw new IllegalStateException("the change fails after it was audited");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(count(resource)).isZero();
    }

    @Test
    void changesCannotBeAuditedOutsideTheirTransaction() {
        assertThatThrownBy(() -> audit.record(AuditEvent.success("audit-test", "test.change", "test/x")))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void theTrailIsAppendOnly() {
        assertThatThrownBy(() ->
                        jdbc.sql("update audit_event set outcome = 'SUCCESS'").update())
                .hasStackTraceContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("delete from audit_event").update()).hasStackTraceContaining("append-only");
    }

    @Test
    void unsafeRequestIdsAreReplaced() {
        MvcTestResult result = mvc.get()
                .uri("/actuator/health")
                .header(RequestIdFilter.HEADER, "bad\nid")
                .exchange();

        assertThat(result.getResponse().getHeader(RequestIdFilter.HEADER))
                .isNotBlank()
                .doesNotContain("\n");
    }

    private static MockMvcRequestBuilder openAccount(ApiClient client, String kind) {
        return client.post("/api/v1/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"name": "audited", "currency": "USD", "kind": "%s"}
                        """.formatted(kind));
    }

    private static MockMvcRequestBuilder transfer(ApiClient client, UUID from, UUID to, long amount) {
        return client.post("/api/v1/transfers")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"sourceAccountId": "%s", "destinationAccountId": "%s", "amount": %d, "currency": "USD"}
                        """.formatted(from, to, amount));
    }

    private static MvcTestResult exchange(MockMvcRequestBuilder request, String requestId) {
        MvcTestResult result = request.header(RequestIdFilter.HEADER, requestId).exchange();
        assertThat(result.getResponse().getHeader(RequestIdFilter.HEADER)).isEqualTo(requestId);
        return result;
    }

    private UUID id(MvcTestResult result) {
        assertThat(result).hasStatus(201);
        return UUID.fromString(json.readTree(result.getResponse().getContentAsByteArray())
                .get("id")
                .asString());
    }

    private List<Row> rows(String requestId) {
        return jdbc.sql("""
                select actor, action, resource, outcome, detail from audit_event
                where request_id = ? order by id
                """).param(requestId).query(Row.class).list();
    }

    private long count(String resource) {
        return jdbc.sql("select count(*) from audit_event where resource = ?")
                .param(resource)
                .query(Long.class)
                .single();
    }

    private static String requestId() {
        return UUID.randomUUID().toString();
    }
}
