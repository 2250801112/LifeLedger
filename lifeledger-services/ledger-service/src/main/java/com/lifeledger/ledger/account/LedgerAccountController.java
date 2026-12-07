package com.lifeledger.ledger.account;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.lifeledger.ledger.http.LedgerRequestFields;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.Getter;
import org.hibernate.validator.constraints.CodePointLength;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;
import javax.validation.constraints.NotBlank;
import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/ledgers/{ledgerId}/accounts")
class LedgerAccountController {

    private final LedgerAccountService service;

    LedgerAccountController(LedgerAccountService service) {
        this.service = service;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "创建账本账户", security = @SecurityRequirement(name = "bearerAuth"))
    AccountResponse create(@Parameter(hidden = true) @AuthenticationPrincipal Jwt principal,
                           @PathVariable("ledgerId") String ledgerId,
                           @Valid @RequestBody CreateAccountRequest request) {
        LedgerAccount account = service.create(Long.parseLong(principal.getSubject()),
                LedgerRequestFields.parsePositiveId(ledgerId), request.name);
        return new AccountResponse(account);
    }

    @GetMapping
    @Operation(summary = "查询账本账户", security = @SecurityRequirement(name = "bearerAuth"))
    List<AccountResponse> list(@Parameter(hidden = true) @AuthenticationPrincipal Jwt principal,
                               @PathVariable("ledgerId") String ledgerId) {
        return service.list(Long.parseLong(principal.getSubject()), LedgerRequestFields.parsePositiveId(ledgerId)).stream()
                .map(AccountResponse::new)
                .collect(Collectors.toList());
    }

    static final class CreateAccountRequest {

        @NotBlank
        @CodePointLength(max = 100)
        private final String name;

        @JsonCreator
        CreateAccountRequest(@JsonProperty("name") @Schema(implementation = String.class, example = "微信", maxLength = 100)
                             JsonNode name) {
            this.name = LedgerRequestFields.normalizeName(name);
        }
    }

    @Getter
    static final class AccountResponse {

        private final String id;
        private final String ledgerId;
        private final String name;

        AccountResponse(LedgerAccount account) {
            this.id = account.getId().toString();
            this.ledgerId = Long.toString(account.getLedgerId());
            this.name = account.getName();
        }
    }
}
