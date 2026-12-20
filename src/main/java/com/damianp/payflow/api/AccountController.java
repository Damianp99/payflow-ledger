package com.damianp.payflow.api;

import com.damianp.payflow.api.dto.AccountResponse;
import com.damianp.payflow.api.dto.CreateAccountRequest;
import com.damianp.payflow.api.dto.LedgerEntryResponse;
import com.damianp.payflow.domain.Account;
import com.damianp.payflow.service.AccountService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/accounts")
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @PostMapping
    public ResponseEntity<AccountResponse> create(@Valid @RequestBody CreateAccountRequest request) {
        Account created = accountService.createAccount(request.ownerName(), request.currency());
        return ResponseEntity
                .created(URI.create("/api/v1/accounts/" + created.getId()))
                .body(AccountResponse.from(created));
    }

    @GetMapping("/{accountId}")
    public AccountResponse getById(@PathVariable UUID accountId) {
        return AccountResponse.from(accountService.getAccount(accountId));
    }

    @GetMapping("/{accountId}/entries")
    public List<LedgerEntryResponse> getEntries(
            @PathVariable UUID accountId,
            @RequestParam(defaultValue = "25") int limit
    ) {
        return accountService.getEntries(accountId, limit).stream()
                .map(LedgerEntryResponse::from)
                .toList();
    }
}
