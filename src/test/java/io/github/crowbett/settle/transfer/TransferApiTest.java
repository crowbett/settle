package io.github.crowbett.settle.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.crowbett.settle.ApiClient;
import io.github.crowbett.settle.ApiClients;
import io.github.crowbett.settle.IntegrationTest;
import io.github.crowbett.settle.account.AccountView;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
class TransferApiTest {

    @Autowired
    ApiClients clients;

    @Autowired
    JsonMapper json;

    ApiClient client;

    @BeforeEach
    void registerClient() {
        client = clients.registerWithAllScopes();
    }

    @Test
    void movesMoneyAndRecordsBalancedPostings() {
        UUID alice = customer("USD");
        UUID bob = customer("USD");
        fund(alice, 10_000);

        MvcTestResult result = transfer(key(), alice, bob, 2_500, "USD");

        assertThat(result).hasStatus(201).headers().containsHeader("Location");
        TransferView transfer = read(result, TransferView.class);
        assertThat(transfer.postings())
                .extracting(TransferView.PostingView::accountId, TransferView.PostingView::amount)
                .containsExactly(tuple(alice, -2_500L), tuple(bob, 2_500L));
        assertThat(balance(alice)).isEqualTo(7_500);
        assertThat(balance(bob)).isEqualTo(2_500);
        assertThat(client.get("/api/v1/transfers/{id}", transfer.id())).hasStatusOk();
    }

    @Test
    void retryWithTheSameKeyReturnsTheOriginalTransferWithoutMovingMoneyTwice() {
        UUID alice = customer("USD");
        UUID bob = customer("USD");
        fund(alice, 1_000);
        String key = key();

        TransferView first = read(transfer(key, alice, bob, 400, "USD"), TransferView.class);
        MvcTestResult retry = transfer(key, alice, bob, 400, "USD");

        assertThat(retry).hasStatusOk().headers().hasValue(TransferController.REPLAYED, "true");
        assertThat(read(retry, TransferView.class).id()).isEqualTo(first.id());
        assertThat(balance(alice)).isEqualTo(600);
        assertThat(balance(bob)).isEqualTo(400);
    }

    @Test
    void idempotencyKeysAreScopedToTheClient() {
        ApiClient other = clients.registerWithAllScopes();
        UUID alice = customer("USD");
        UUID bob = customer("USD");
        fund(alice, 1_000);
        UUID carol = open(other, "CUSTOMER", "USD");
        UUID dave = open(other, "CUSTOMER", "USD");
        fund(other, carol, 1_000);
        String key = key();

        MvcTestResult mine = transfer(client, key, alice, bob, 100, "USD");
        MvcTestResult theirs = transfer(other, key, carol, dave, 100, "USD");

        assertThat(mine).hasStatus(201);
        assertThat(theirs).hasStatus(201);
        assertThat(read(theirs, TransferView.class).id())
                .isNotEqualTo(read(mine, TransferView.class).id());
        assertThat(balance(bob)).isEqualTo(100);
        assertThat(balance(other, dave)).isEqualTo(100);
    }

    @Test
    void anotherClientsAccountLooksExactlyLikeAMissingOne() {
        UUID alice = customer("USD");
        ApiClient other = clients.registerWithAllScopes();

        MvcTestResult theirs = other.get("/api/v1/accounts/{id}", alice).exchange();
        MvcTestResult missing =
                other.get("/api/v1/accounts/{id}", UUID.randomUUID()).exchange();

        assertProblem(theirs, 404, "account-not-found");
        assertProblem(missing, 404, "account-not-found");
        assertProblem(other.get("/api/v1/accounts/{id}/postings", alice).exchange(), 404, "account-not-found");
    }

    @Test
    void clientsCannotDebitAnotherClientsAccount() {
        UUID alice = customer("USD");
        fund(alice, 1_000);
        ApiClient other = clients.registerWithAllScopes();
        UUID mallory = open(other, "CUSTOMER", "USD");

        assertProblem(transfer(other, key(), alice, mallory, 500, "USD"), 404, "account-not-found");
        assertThat(balance(alice)).isEqualTo(1_000);
        assertThat(balance(other, mallory)).isZero();
    }

    @Test
    void clientsCanPayIntoAnotherClientsAccountAndBothSidesSeeTheTransfer() {
        UUID alice = customer("USD");
        fund(alice, 1_000);
        ApiClient payee = clients.registerWithAllScopes();
        ApiClient bystander = clients.registerWithAllScopes();
        UUID carol = open(payee, "CUSTOMER", "USD");

        TransferView transfer = read(transfer(key(), alice, carol, 300, "USD"), TransferView.class);

        assertThat(balance(payee, carol)).isEqualTo(300);
        assertThat(client.get("/api/v1/transfers/{id}", transfer.id())).hasStatusOk();
        assertThat(payee.get("/api/v1/transfers/{id}", transfer.id())).hasStatusOk();
        assertProblem(bystander.get("/api/v1/transfers/{id}", transfer.id()).exchange(), 404, "transfer-not-found");
    }

    @Test
    void reusingAKeyForADifferentRequestIsRejected() {
        UUID alice = customer("USD");
        UUID bob = customer("USD");
        fund(alice, 1_000);
        String key = key();
        transfer(key, alice, bob, 400, "USD");

        assertProblem(transfer(key, alice, bob, 401, "USD"), 422, "idempotency-key-reused");
        assertThat(balance(alice)).isEqualTo(600);
    }

    @Test
    void customerAccountsCannotBeOverdrawn() {
        UUID alice = customer("USD");
        UUID bob = customer("USD");
        fund(alice, 100);

        assertProblem(transfer(key(), alice, bob, 101, "USD"), 422, "insufficient-funds");
        assertThat(balance(alice)).isEqualTo(100);
        assertThat(balance(bob)).isZero();
    }

    @Test
    void rejectsCurrencyMismatches() {
        UUID dollars = customer("USD");
        UUID euros = customer("EUR");
        fund(dollars, 100);

        assertProblem(transfer(key(), dollars, euros, 50, "USD"), 422, "currency-mismatch");
        assertThat(balance(dollars)).isEqualTo(100);
    }

    @Test
    void rejectsTransfersToTheSameAccount() {
        UUID alice = customer("USD");
        assertProblem(transfer(key(), alice, alice, 1, "USD"), 422, "same-account");
    }

    @Test
    void unknownAccountsAreNotFound() {
        UUID alice = customer("USD");
        fund(alice, 100);
        assertProblem(transfer(key(), alice, UUID.randomUUID(), 1, "USD"), 404, "account-not-found");
        assertThat(balance(alice)).isEqualTo(100);
    }

    @Test
    void requiresAnIdempotencyKey() {
        assertThat(client.post("/api/v1/transfers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(UUID.randomUUID(), UUID.randomUUID(), 1, "USD")))
                .hasStatus(400);
    }

    @Test
    void validatesTheRequestBody() {
        assertThat(transfer(key(), UUID.randomUUID(), UUID.randomUUID(), 0, "USD"))
                .hasStatus(400);
        assertThat(transfer(key(), UUID.randomUUID(), UUID.randomUUID(), 1, "XYZ"))
                .hasStatus(400);
    }

    @Test
    void statementPagesThroughPostingsWithACursor() {
        UUID alice = customer("USD");
        UUID bob = customer("USD");
        fund(alice, 1_000);
        for (int i = 0; i < 4; i++) {
            transfer(key(), alice, bob, 10, "USD");
        }

        StatementPage first = statement(alice, 0, 3);
        StatementPage second = statement(alice, first.nextCursor() == null ? 0 : first.nextCursor(), 3);

        assertThat(first.items()).hasSize(3);
        assertThat(first.nextCursor()).isNotNull();
        assertThat(second.items()).hasSize(2);
        assertThat(second.nextCursor()).isNull();
        assertThat(first.items().getFirst().amount()).isEqualTo(1_000);
        assertThat(second.items()).allSatisfy(line -> assertThat(line.amount()).isEqualTo(-10));
    }

    private UUID customer(String currency) {
        return open("CUSTOMER", currency);
    }

    private void fund(UUID account, long amount) {
        fund(client, account, amount);
    }

    private void fund(ApiClient as, UUID account, long amount) {
        UUID treasury = open(as, "SYSTEM", "USD");
        assertThat(transfer(as, key(), treasury, account, amount, "USD")).hasStatus(201);
    }

    private UUID open(String kind, String currency) {
        return open(client, kind, currency);
    }

    private UUID open(ApiClient as, String kind, String currency) {
        MvcTestResult result = as.post("/api/v1/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"name": "test", "currency": "%s", "kind": "%s"}
                        """.formatted(currency, kind))
                .exchange();
        assertThat(result).hasStatus(201);
        return read(result, AccountView.class).id();
    }

    private long balance(UUID account) {
        return balance(client, account);
    }

    private long balance(ApiClient as, UUID account) {
        MvcTestResult result = as.get("/api/v1/accounts/{id}", account).exchange();
        assertThat(result).hasStatusOk();
        return read(result, AccountView.class).balance();
    }

    private StatementPage statement(UUID account, long after, int limit) {
        MvcTestResult result = client.get(
                        "/api/v1/accounts/{id}/postings?after={after}&limit={limit}", account, after, limit)
                .exchange();
        assertThat(result).hasStatusOk();
        return read(result, StatementPage.class);
    }

    private MvcTestResult transfer(String key, UUID from, UUID to, long amount, String currency) {
        return transfer(client, key, from, to, amount, currency);
    }

    private MvcTestResult transfer(ApiClient as, String key, UUID from, UUID to, long amount, String currency) {
        return as.post("/api/v1/transfers")
                .header(TransferController.IDEMPOTENCY_KEY, key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(from, to, amount, currency))
                .exchange();
    }

    private static String body(UUID from, UUID to, long amount, String currency) {
        return """
                {"sourceAccountId": "%s", "destinationAccountId": "%s", "amount": %d, "currency": "%s"}
                """.formatted(from, to, amount, currency);
    }

    private static void assertProblem(MvcTestResult result, int status, String type) {
        assertThat(result).hasStatus(status).bodyJson().extractingPath("$.type").isEqualTo("/problems/" + type);
    }

    private <T> T read(MvcTestResult result, Class<T> type) {
        return json.readValue(result.getResponse().getContentAsByteArray(), type);
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
