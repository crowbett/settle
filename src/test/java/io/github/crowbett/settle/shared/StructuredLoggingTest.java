package io.github.crowbett.settle.shared;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.crowbett.settle.ApiClient;
import io.github.crowbett.settle.ApiClients;
import io.github.crowbett.settle.IntegrationTest;
import io.github.crowbett.settle.account.AccountKind;
import io.github.crowbett.settle.account.AccountService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Production logs are one JSON object per line, and every line written for a request carries its ids. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class StructuredLoggingTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

    @Autowired
    ApiClients clients;

    @Autowired
    AccountService accounts;

    @Autowired
    JsonMapper json;

    @Test
    void aTransferIsLoggedAsJsonWithItsRequestAndTraceIds(CapturedOutput output) {
        ApiClient client = clients.register("transfers:write");
        UUID treasury = accounts.open(client.id(), "treasury", "USD", AccountKind.SYSTEM)
                .id();
        UUID alice =
                accounts.open(client.id(), "alice", "USD", AccountKind.CUSTOMER).id();
        String requestId = "logging-" + UUID.randomUUID();

        assertThat(client.post("/api/v1/transfers")
                        .header(RequestIdFilter.HEADER, requestId)
                        .header("traceparent", "00-" + TRACE_ID + "-00f067aa0ba902b7-01")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceAccountId": "%s", "destinationAccountId": "%s", "amount": 7, "currency": "USD"}
                                """.formatted(treasury, alice)))
                .hasStatus(201);

        JsonNode line = output.getOut()
                .lines()
                .filter(text -> text.contains(requestId))
                .map(json::readTree)
                .filter(log -> log.path("message").asString().startsWith("Transfer "))
                .findFirst()
                .orElseThrow();
        assertThat(line.path("log").path("level").asString()).isEqualTo("INFO");
        assertThat(line.path("requestId").asString()).isEqualTo(requestId);
        assertThat(line.path("traceId").asString()).isEqualTo(TRACE_ID);
        assertThat(line.path("message").asString()).contains("moved 7 USD from " + treasury + " to " + alice);
    }
}
