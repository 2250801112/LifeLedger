package com.lifeledger.ledger.book;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.lifeledger.ledger.http.LedgerRequestFields;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseStatus;

import javax.validation.Valid;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;
import java.util.List;
import java.util.stream.Collectors;

@RestController
class LedgerBookController {

    private final LedgerBookService service;

    LedgerBookController(LedgerBookService service) {
        this.service = service;
    }

    @PostMapping(path = "/api/v1/ledgers", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "创建个人账本", security = @SecurityRequirement(name = "bearerAuth"))
    LedgerResponse create(@Parameter(hidden = true) @AuthenticationPrincipal Jwt principal,
                         @Valid @RequestBody CreateLedgerRequest request) {
        LedgerBook ledger = service.create(Long.parseLong(principal.getSubject()), request.name);
        return new LedgerResponse(ledger);
    }

    @GetMapping("/api/v1/ledgers")
    @Operation(summary = "查询我的账本", security = @SecurityRequirement(name = "bearerAuth"))
    List<LedgerResponse> list(@Parameter(hidden = true) @AuthenticationPrincipal Jwt principal) {
        return service.list(Long.parseLong(principal.getSubject())).stream()
                .map(LedgerResponse::new)
                .collect(Collectors.toList());
    }

    /** Verifies access and optionally reports the latest committed event needed by the consumer. */
    @GetMapping("/internal/v1/ledgers/{ledgerId}/access")
    ResponseEntity<Void> requireAccess(@PathVariable String ledgerId, @AuthenticationPrincipal Jwt principal,
                                       @RequestParam(defaultValue = "false") boolean projection) {
        long ledger = LedgerRequestFields.parsePositiveId(ledgerId);
        service.requireOwnedLedger(Long.parseLong(principal.getSubject()), ledger);
        var response = ResponseEntity.noContent();
        if (projection) {
            response.header("X-LifeLedger-Record-Order", service.projectionRecordOrder(ledger));
        }
        return response.build();
    }

    static final class CreateLedgerRequest {

        @NotBlank
        @Size(max = 100)
        private final String name;

        @JsonCreator
        CreateLedgerRequest(@JsonProperty("name") @Schema(implementation = String.class, example = "日常账本")
                            JsonNode name) {
            this.name = name != null && name.isTextual() ? name.textValue().strip() : null;
        }
    }

    static final class LedgerResponse {

        private final LedgerBook ledger;

        LedgerResponse(LedgerBook ledger) {
            this.ledger = ledger;
        }

        public String getId() {
            return ledger.getId().toString();
        }

        public String getName() {
            return ledger.getName();
        }

        public String getCurrency() {
            return ledger.getCurrency();
        }

        public String getTimeZone() {
            return ledger.getTimeZone();
        }
    }
}
