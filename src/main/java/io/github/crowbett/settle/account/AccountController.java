package io.github.crowbett.settle.account;

import io.github.crowbett.settle.shared.IsoCurrency;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

@RestController
@RequestMapping("/api/v1/accounts")
class AccountController {

    private final AccountService accounts;

    AccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    record OpenAccountRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull @IsoCurrency String currency,
            @NotNull AccountKind kind) {}

    @PostMapping
    ResponseEntity<AccountView> open(@Valid @RequestBody OpenAccountRequest request, UriComponentsBuilder uri) {
        AccountView account = accounts.open(request.name(), request.currency(), request.kind());
        return ResponseEntity.created(uri.path("/api/v1/accounts/{id}").build(account.id()))
                .body(account);
    }

    @GetMapping("/{id}")
    AccountView get(@PathVariable UUID id) {
        return accounts.get(id);
    }
}
