package io.github.crowbett.settle.account;

import io.github.crowbett.settle.shared.IsoCurrency;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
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

    static final String ADMIN_SCOPE = "admin";
    /** Opening system accounts and nothing more: what a gateway needs for its clearing accounts, without admin. */
    static final String SYSTEM_ACCOUNTS_SCOPE = "accounts:system";

    private final AccountService accounts;

    AccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    record OpenAccountRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull @IsoCurrency String currency,
            @NotNull AccountKind kind) {}

    /**
     * System accounts (treasury, fees, settlement, clearing) can go negative, so opening one also needs the
     * accounts:system scope, or admin, which includes it.
     */
    @PostMapping
    ResponseEntity<AccountView> open(
            @Valid @RequestBody OpenAccountRequest request, Authentication caller, UriComponentsBuilder uri) {
        if (request.kind() == AccountKind.SYSTEM
                && !hasScope(caller, SYSTEM_ACCOUNTS_SCOPE)
                && !hasScope(caller, ADMIN_SCOPE)) {
            throw new AdminScopeRequiredException();
        }
        AccountView account = accounts.open(caller.getName(), request.name(), request.currency(), request.kind());
        return ResponseEntity.created(uri.path("/api/v1/accounts/{id}").build(account.id()))
                .body(account);
    }

    @GetMapping("/{id}")
    AccountView get(@PathVariable UUID id, Authentication caller) {
        return accounts.get(id, caller.getName());
    }

    private static boolean hasScope(Authentication caller, String scope) {
        return caller.getAuthorities().stream().anyMatch(a -> ("SCOPE_" + scope).equals(a.getAuthority()));
    }
}
