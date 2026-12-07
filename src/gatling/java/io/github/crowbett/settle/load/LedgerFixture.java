package io.github.crowbett.settle.load;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/**
 * Prepares a load test through the public API, outside the measurement: a demo-admin token, a treasury and customer
 * accounts funded far beyond what the run can spend, so no transfer is refused for lack of funds.
 */
record LedgerFixture(String token, List<String> customers) {

    private static final long FUNDING = 1_000_000_000L;
    private static final JsonMapper JSON = new JsonMapper();

    static LedgerFixture prepare(String baseUrl, int customerCount) {
        try (HttpClient http = HttpClient.newHttpClient()) {
            String token = token(http, baseUrl);
            Api api = new Api(http, baseUrl, token);
            String treasury = api.open("treasury", "SYSTEM");
            List<String> customers = new ArrayList<>();
            for (int i = 0; i < customerCount; i++) {
                String customer = api.open("customer " + i, "CUSTOMER");
                api.transfer(treasury, customer, FUNDING);
                customers.add(customer);
            }
            return new LedgerFixture(token, List.copyOf(customers));
        } catch (IOException e) {
            throw new IllegalStateException("Could not prepare the ledger at " + baseUrl, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static String token(HttpClient http, String baseUrl) throws IOException, InterruptedException {
        String basic =
                Base64.getEncoder().encodeToString("demo-admin:demo-admin-secret".getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/oauth2/token"))
                .header("Authorization", "Basic " + basic)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "grant_type=client_credentials&scope=accounts:read%20accounts:write%20transfers:write%20admin"))
                .build();
        return JSON.readTree(send(http, request, 200)).get("access_token").asString();
    }

    private static String send(HttpClient http, HttpRequest request, int expectedStatus)
            throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != expectedStatus) {
            throw new IllegalStateException(
                    request.uri() + " returned " + response.statusCode() + ": " + response.body());
        }
        return response.body();
    }

    private record Api(HttpClient http, String baseUrl, String token) {

        String open(String name, String kind) throws IOException, InterruptedException {
            String body = """
                    {"name": "%s", "currency": "USD", "kind": "%s"}""".formatted(name, kind);
            return JSON.readTree(send(http, post("/api/v1/accounts", body).build(), 201))
                    .get("id")
                    .asString();
        }

        void transfer(String from, String to, long amount) throws IOException, InterruptedException {
            String body = """
                    {"sourceAccountId": "%s", "destinationAccountId": "%s", "amount": %d, "currency": "USD"}""".formatted(from, to, amount);
            send(
                    http,
                    post("/api/v1/transfers", body)
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .build(),
                    201);
        }

        private HttpRequest.Builder post(String path, String body) {
            return HttpRequest.newBuilder(URI.create(baseUrl + path))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
        }
    }
}
