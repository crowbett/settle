package io.github.crowbett.settle.transfer;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.github.crowbett.settle.shared.IsoCurrency;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

@RestController
@RequestMapping("/api/v1")
class TransferController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String REPLAYED = "Idempotent-Replayed";

    /** A pending transfer reserves money for at most 30 days. */
    static final long MAX_TIMEOUT_SECONDS = 30L * 24 * 60 * 60;

    private final TransferService transfers;

    TransferController(TransferService transfers) {
        this.transfers = transfers;
    }

    /** With {@code "pending": true} and a {@code timeoutSeconds}, reserves the amount instead of moving it. */
    record CreateTransferRequest(
            @NotNull UUID sourceAccountId,
            @NotNull UUID destinationAccountId,
            @Positive long amount,
            @NotNull @IsoCurrency String currency,
            @Size(max = 255) @Nullable String description,
            @Nullable Boolean pending,
            @Positive @Max(MAX_TIMEOUT_SECONDS) @Nullable Long timeoutSeconds) {

        @JsonIgnore
        @AssertTrue(message = "timeoutSeconds is required for a pending transfer, and allowed only for one") boolean isTimeoutOnlyWhenPending() {
            return Boolean.TRUE.equals(pending) == (timeoutSeconds != null);
        }

        CreateTransfer toCommand() {
            return new CreateTransfer(
                    sourceAccountId,
                    destinationAccountId,
                    amount,
                    currency,
                    description,
                    timeoutSeconds == null ? null : Duration.ofSeconds(timeoutSeconds));
        }
    }

    /** Posts {@code amount} of the pending transfer, or all of it when the amount or the whole body is left out. */
    record PostPendingTransferRequest(@Positive @Nullable Long amount) {}

    @PostMapping("/transfers")
    ResponseEntity<TransferView> create(
            @RequestHeader(IDEMPOTENCY_KEY) @NotBlank @Size(max = 255) String idempotencyKey,
            @Valid @RequestBody CreateTransferRequest request,
            Authentication caller,
            UriComponentsBuilder uri) {
        return respond(transfers.create(caller.getName(), idempotencyKey, request.toCommand()), uri);
    }

    @PostMapping("/transfers/{id}/post")
    ResponseEntity<TransferView> post(
            @PathVariable UUID id,
            @RequestHeader(IDEMPOTENCY_KEY) @NotBlank @Size(max = 255) String idempotencyKey,
            @Valid @RequestBody(required = false) @Nullable PostPendingTransferRequest request,
            Authentication caller,
            UriComponentsBuilder uri) {
        Long amount = request == null ? null : request.amount();
        return respond(transfers.post(caller.getName(), idempotencyKey, id, amount), uri);
    }

    @PostMapping("/transfers/{id}/void")
    ResponseEntity<TransferView> voidPending(
            @PathVariable UUID id,
            @RequestHeader(IDEMPOTENCY_KEY) @NotBlank @Size(max = 255) String idempotencyKey,
            Authentication caller,
            UriComponentsBuilder uri) {
        return respond(transfers.voidPending(caller.getName(), idempotencyKey, id), uri);
    }

    @GetMapping("/transfers/{id}")
    TransferView get(@PathVariable UUID id, Authentication caller) {
        return transfers.get(id, caller.getName());
    }

    @GetMapping("/accounts/{accountId}/postings")
    StatementPage statement(
            @PathVariable UUID accountId,
            Authentication caller,
            @RequestParam(defaultValue = "0") @Min(0) long after,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return transfers.statement(accountId, caller.getName(), after, limit);
    }

    /** 201 with the new transfer's location, or 200 marked as a replay when an earlier request with the key won. */
    private static ResponseEntity<TransferView> respond(TransferResult result, UriComponentsBuilder uri) {
        TransferView transfer = result.transfer();
        if (result.replayed()) {
            return ResponseEntity.ok().header(REPLAYED, "true").body(transfer);
        }
        return ResponseEntity.created(uri.path("/api/v1/transfers/{id}").build(transfer.id()))
                .body(transfer);
    }
}
