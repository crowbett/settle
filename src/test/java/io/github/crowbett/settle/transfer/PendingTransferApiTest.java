package io.github.crowbett.settle.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.crowbett.settle.ApiClient;
import io.github.crowbett.settle.ApiClients;
import io.github.crowbett.settle.IntegrationTest;
import io.github.crowbett.settle.TestClock;
import io.github.crowbett.settle.account.AccountView;
import java.time.Duration;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

/** Pending transfers over HTTP: reserve, then post in full or in part, void, or let them expire. */
@IntegrationTest
class PendingTransferApiTest {

    private static final long HOUR = 3_600;

    @Autowired
    ApiClients clients;

    @Autowired
    JsonMapper json;

    @Autowired
    TestClock clock;

    @Autowired
    JdbcClient jdbc;

    ApiClient client;
    UUID alice;
    UUID bob;

    @BeforeEach
    void openAccounts() {
        client = clients.registerWithAllScopes();
        alice = open(client, "CUSTOMER");
        bob = open(client, "CUSTOMER");
        UUID treasury = open(client, "SYSTEM");
        assertThat(transfer(key(), treasury, alice, 1_000)).hasStatus(201);
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void aPendingTransferReservesTheAmountWithoutMovingIt() {
        MvcTestResult result = hold(key(), alice, bob, 600, HOUR);

        assertThat(result).hasStatus(201).headers().containsHeader("Location");
        TransferView pending = read(result, TransferView.class);
        assertThat(pending.type()).isEqualTo(TransferType.PENDING);
        assertThat(pending.postings()).isEmpty();
        assertThat(pending.expiresAt()).isEqualTo(pending.createdAt().plusSeconds(HOUR));
        assertAccount(alice, 1_000, 600, 0, 400);
        assertAccount(bob, 0, 0, 600, 0);
    }

    @Test
    void aTransferAnswersWithTheInstantsItStores() {
        // Linux clocks tick in nanoseconds and Postgres keeps microseconds; one nanosecond makes any clock do so.
        clock.advance(Duration.ofNanos(1));
        TransferView created = read(hold(key(), alice, bob, 100, HOUR), TransferView.class);

        TransferView stored =
                read(client.get("/api/v1/transfers/{id}", created.id()).exchange(), TransferView.class);
        assertThat(stored.createdAt()).isEqualTo(created.createdAt());
        assertThat(stored.expiresAt()).isEqualTo(created.expiresAt());
    }

    @Test
    void reservedMoneyCannotBeSpentTwice() {
        hold(key(), alice, bob, 600, HOUR);

        assertProblem(transfer(key(), alice, bob, 401), 422, "insufficient-funds");
        assertProblem(hold(key(), alice, bob, 401, HOUR), 422, "insufficient-funds");
        assertThat(transfer(key(), alice, bob, 400)).hasStatus(201);
        assertAccount(alice, 600, 600, 0, 0);
    }

    @Test
    void postingMovesTheWholeAmountByDefault() {
        TransferView pending = read(hold(key(), alice, bob, 600, HOUR), TransferView.class);

        MvcTestResult result = post(key(), pending.id(), null);

        assertThat(result).hasStatus(201).headers().containsHeader("Location");
        TransferView posted = read(result, TransferView.class);
        assertThat(posted.type()).isEqualTo(TransferType.POST);
        assertThat(posted.pendingId()).isEqualTo(pending.id());
        assertThat(posted.postings())
                .extracting(TransferView.PostingView::accountId, TransferView.PostingView::amount)
                .containsExactly(tuple(alice, -600L), tuple(bob, 600L));
        assertAccount(alice, 400, 0, 0, 400);
        assertAccount(bob, 600, 0, 0, 600);
        assertAudited("transfer.post", posted.id());
    }

    @Test
    void aPartialPostReleasesTheRemainder() {
        TransferView pending = read(hold(key(), alice, bob, 1_000, HOUR), TransferView.class);

        TransferView posted = read(post(key(), pending.id(), 600L), TransferView.class);

        assertThat(posted.amount()).isEqualTo(600);
        assertAccount(alice, 400, 0, 0, 400);
        assertAccount(bob, 600, 0, 0, 600);
        assertThat(transfer(key(), alice, bob, 400))
                .as("the released 400 can be spent")
                .hasStatus(201);
    }

    @Test
    void voidingReleasesEverythingAndMovesNothing() {
        TransferView pending = read(hold(key(), alice, bob, 600, HOUR), TransferView.class);

        MvcTestResult result = voidPending(key(), pending.id());

        assertThat(result).hasStatus(201);
        TransferView voided = read(result, TransferView.class);
        assertThat(voided.type()).isEqualTo(TransferType.VOID);
        assertThat(voided.amount()).isEqualTo(600);
        assertThat(voided.postings()).isEmpty();
        assertAccount(alice, 1_000, 0, 0, 1_000);
        assertAccount(bob, 0, 0, 0, 0);
        assertAudited("transfer.void", voided.id());
    }

    private void assertAudited(String action, UUID transfer) {
        assertThat(jdbc.sql("""
                        select count(*) from audit_event
                        where actor = :actor and action = :action and resource = :resource and outcome = 'SUCCESS'
                        """)
                        .param("actor", client.id())
                        .param("action", action)
                        .param("resource", "transfer/" + transfer)
                        .query(Long.class)
                        .single())
                .isOne();
    }

    @Test
    void aPendingTransferIsResolvedOnlyOnce() {
        TransferView pending = read(hold(key(), alice, bob, 600, HOUR), TransferView.class);
        TransferView posted = read(post(key(), pending.id(), 100L), TransferView.class);

        MvcTestResult voidAfterPost = voidPending(key(), pending.id());
        MvcTestResult secondPost = post(key(), pending.id(), 100L);

        assertProblem(voidAfterPost, 409, "pending-transfer-resolved");
        assertThat(voidAfterPost)
                .bodyJson()
                .extractingPath("$.detail")
                .asString()
                .contains(posted.id().toString());
        assertThat(voidAfterPost).bodyJson().isLenientlyEqualTo("""
                        {"resolutionType": "POST", "resolutionId": "%s"}
                        """.formatted(posted.id()));
        assertProblem(secondPost, 409, "pending-transfer-resolved");
        assertAccount(alice, 900, 0, 0, 900);
    }

    @Test
    void aRetriedPostReplaysTheOriginal() {
        TransferView pending = read(hold(key(), alice, bob, 600, HOUR), TransferView.class);
        String key = key();
        TransferView first = read(post(key, pending.id(), 250L), TransferView.class);

        MvcTestResult retry = post(key, pending.id(), 250L);

        assertThat(retry).hasStatusOk().headers().hasValue(TransferController.REPLAYED, "true");
        assertThat(read(retry, TransferView.class).id()).isEqualTo(first.id());
        assertProblem(post(key, pending.id(), 300L), 422, "idempotency-key-reused");
        assertProblem(voidPending(key, pending.id()), 422, "idempotency-key-reused");
        assertAccount(alice, 750, 0, 0, 750);
    }

    @Test
    void postingMoreThanIsHeldIsRejectedAndKeepsTheHold() {
        TransferView pending = read(hold(key(), alice, bob, 600, HOUR), TransferView.class);

        assertProblem(post(key(), pending.id(), 601L), 422, "amount-exceeds-pending");
        assertAccount(alice, 1_000, 600, 0, 400);
        assertThat(post(key(), pending.id(), 600L)).hasStatus(201);
    }

    @Test
    void onlyAPendingTransferCanBePostedOrVoided() {
        TransferView immediate = read(transfer(key(), alice, bob, 100), TransferView.class);

        assertProblem(post(key(), immediate.id(), null), 409, "transfer-not-pending");
        assertProblem(voidPending(key(), immediate.id()), 409, "transfer-not-pending");
        assertProblem(voidPending(key(), UUID.randomUUID()), 404, "transfer-not-found");
    }

    @Test
    void onlyTheClientThatReservedTheMoneyCanResolveIt() {
        TransferView pending = read(hold(key(), alice, bob, 600, HOUR), TransferView.class);
        ApiClient other = clients.registerWithAllScopes();

        assertProblem(
                other.post("/api/v1/transfers/{id}/post", pending.id())
                        .header(TransferController.IDEMPOTENCY_KEY, key())
                        .exchange(),
                404,
                "transfer-not-found");
        assertProblem(
                other.post("/api/v1/transfers/{id}/void", pending.id())
                        .header(TransferController.IDEMPOTENCY_KEY, key())
                        .exchange(),
                404,
                "transfer-not-found");
        assertAccount(alice, 1_000, 600, 0, 400);
    }

    @Test
    void anExpiredPendingTransferCanNeitherBePostedNorVoided() {
        TransferView pending = read(hold(key(), alice, bob, 600, 60), TransferView.class);
        clock.advance(Duration.ofSeconds(60));

        assertProblem(post(key(), pending.id(), null), 409, "pending-transfer-expired");
        assertProblem(voidPending(key(), pending.id()), 409, "pending-transfer-expired");
        assertAccount(alice, 1_000, 600, 0, 400);
    }

    @Test
    void validatesThePendingFields() {
        String noTimeout = """
                {"sourceAccountId": "%s", "destinationAccountId": "%s", "amount": 1, "currency": "USD",
                 "pending": true}
                """.formatted(alice, bob);
        String timeoutWithoutPending = """
                {"sourceAccountId": "%s", "destinationAccountId": "%s", "amount": 1, "currency": "USD",
                 "timeoutSeconds": 60}
                """.formatted(alice, bob);

        assertThat(create(noTimeout)).hasStatus(400);
        assertThat(create(timeoutWithoutPending)).hasStatus(400);
        assertThat(hold(key(), alice, bob, 1, 0)).hasStatus(400);
        assertThat(hold(key(), alice, bob, 1, TransferController.MAX_TIMEOUT_SECONDS + 1))
                .hasStatus(400);
        assertThat(post(key(), UUID.randomUUID(), 0L)).hasStatus(400);
        assertAccount(alice, 1_000, 0, 0, 1_000);
    }

    private void assertAccount(UUID account, long balance, long pendingDebits, long pendingCredits, long available) {
        MvcTestResult result = client.get("/api/v1/accounts/{id}", account).exchange();
        assertThat(result).hasStatusOk();
        AccountView view = read(result, AccountView.class);
        assertThat(view)
                .extracting(
                        AccountView::balance,
                        AccountView::pendingDebits,
                        AccountView::pendingCredits,
                        AccountView::availableBalance)
                .containsExactly(balance, pendingDebits, pendingCredits, available);
    }

    private UUID open(ApiClient as, String kind) {
        MvcTestResult result = as.post("/api/v1/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"name": "test", "currency": "USD", "kind": "%s"}
                        """.formatted(kind))
                .exchange();
        assertThat(result).hasStatus(201);
        return read(result, AccountView.class).id();
    }

    private MvcTestResult transfer(String key, UUID from, UUID to, long amount) {
        return create(key, """
                {"sourceAccountId": "%s", "destinationAccountId": "%s", "amount": %d, "currency": "USD"}
                """.formatted(from, to, amount));
    }

    private MvcTestResult hold(String key, UUID from, UUID to, long amount, long timeoutSeconds) {
        return create(key, """
                {"sourceAccountId": "%s", "destinationAccountId": "%s", "amount": %d, "currency": "USD",
                 "pending": true, "timeoutSeconds": %d}
                """.formatted(from, to, amount, timeoutSeconds));
    }

    private MvcTestResult create(String body) {
        return create(key(), body);
    }

    private MvcTestResult create(String key, String body) {
        return client.post("/api/v1/transfers")
                .header(TransferController.IDEMPOTENCY_KEY, key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private MvcTestResult post(String key, UUID pendingId, @Nullable Long amount) {
        var request =
                client.post("/api/v1/transfers/{id}/post", pendingId).header(TransferController.IDEMPOTENCY_KEY, key);
        if (amount != null) {
            request = request.contentType(MediaType.APPLICATION_JSON).content("{\"amount\": %d}".formatted(amount));
        }
        return request.exchange();
    }

    private MvcTestResult voidPending(String key, UUID pendingId) {
        return client.post("/api/v1/transfers/{id}/void", pendingId)
                .header(TransferController.IDEMPOTENCY_KEY, key)
                .exchange();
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
