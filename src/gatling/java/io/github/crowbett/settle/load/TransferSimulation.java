package io.github.crowbett.settle.load;

import static io.gatling.javaapi.core.CoreDsl.StringBody;
import static io.gatling.javaapi.core.CoreDsl.constantConcurrentUsers;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Closed-model load on the transfer write path: a fixed number of concurrent clients, each sending its next transfer as
 * soon as the last one is answered, between random pairs of pre-funded accounts. Every request takes the full
 * production path: JWT and scope checks, ownership check, row locks in id order, journal, idempotency key, audit row and
 * outbox row in one transaction, then the after-commit Kafka send.
 *
 * <p>Configured by environment: {@code SETTLE_URL} (http://localhost:8080), {@code USERS} (64), {@code DURATION_SECONDS}
 * (60) and {@code ACCOUNTS} (1000).
 */
public final class TransferSimulation extends Simulation {

    private static final String BASE_URL = setting("SETTLE_URL", "http://localhost:8080");
    private static final int USERS = Integer.parseInt(setting("USERS", "64"));
    private static final int DURATION_SECONDS = Integer.parseInt(setting("DURATION_SECONDS", "60"));
    private static final int ACCOUNTS = Integer.parseInt(setting("ACCOUNTS", "1000"));

    public TransferSimulation() {
        LedgerFixture ledger = LedgerFixture.prepare(BASE_URL, ACCOUNTS);
        List<String> customers = ledger.customers();

        ScenarioBuilder transfers = scenario("transfers")
                .exec(session -> {
                    ThreadLocalRandom random = ThreadLocalRandom.current();
                    int from = random.nextInt(customers.size());
                    int to = (from + 1 + random.nextInt(customers.size() - 1)) % customers.size();
                    return session.set("from", customers.get(from))
                            .set("to", customers.get(to))
                            .set("amount", 1 + random.nextInt(100))
                            .set("key", UUID.randomUUID().toString());
                })
                .exec(http("create transfer")
                        .post("/api/v1/transfers")
                        .header("Idempotency-Key", "#{key}")
                        .body(StringBody("""
                                {"sourceAccountId": "#{from}", "destinationAccountId": "#{to}", \
                                "amount": #{amount}, "currency": "USD"}"""))
                        .asJson()
                        .check(status().is(201)));

        setUp(transfers.injectClosed(constantConcurrentUsers(USERS).during(DURATION_SECONDS)))
                .protocols(http.baseUrl(BASE_URL)
                        .authorizationHeader("Bearer " + ledger.token())
                        .shareConnections())
                .assertions(global().failedRequests().count().is(0L));
    }

    private static String setting(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
