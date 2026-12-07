package io.github.crowbett.settle.transfer;

import io.github.crowbett.settle.shared.IsoCurrency;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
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

    private final TransferService transfers;

    TransferController(TransferService transfers) {
        this.transfers = transfers;
    }

    record CreateTransferRequest(
            @NotNull UUID sourceAccountId,
            @NotNull UUID destinationAccountId,
            @Positive long amount,
            @NotNull @IsoCurrency String currency,
            @Size(max = 255) @Nullable String description) {

        CreateTransfer toCommand() {
            return new CreateTransfer(sourceAccountId, destinationAccountId, amount, currency, description);
        }
    }

    @PostMapping("/transfers")
    ResponseEntity<TransferView> create(
            @RequestHeader(IDEMPOTENCY_KEY) @NotBlank @Size(max = 255) String idempotencyKey,
            @Valid @RequestBody CreateTransferRequest request,
            Authentication caller,
            UriComponentsBuilder uri) {
        TransferResult result = transfers.create(caller.getName(), idempotencyKey, request.toCommand());
        TransferView transfer = result.transfer();
        if (result.replayed()) {
            return ResponseEntity.ok().header(REPLAYED, "true").body(transfer);
        }
        return ResponseEntity.created(uri.path("/api/v1/transfers/{id}").build(transfer.id()))
                .body(transfer);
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
}
