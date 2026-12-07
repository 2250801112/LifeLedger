package com.lifeledger.ledger.category;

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
import javax.validation.constraints.NotNull;
import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/ledgers/{ledgerId}/categories")
class LedgerCategoryController {

    private final LedgerCategoryService service;

    LedgerCategoryController(LedgerCategoryService service) {
        this.service = service;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "创建账本分类", security = @SecurityRequirement(name = "bearerAuth"))
    CategoryResponse create(@Parameter(hidden = true) @AuthenticationPrincipal Jwt principal,
                            @PathVariable("ledgerId") String ledgerId,
                            @Valid @RequestBody CreateCategoryRequest request) {
        LedgerCategory category = service.create(Long.parseLong(principal.getSubject()),
                LedgerRequestFields.parsePositiveId(ledgerId), request.name, request.type);
        return new CategoryResponse(category);
    }

    @GetMapping
    @Operation(summary = "查询账本分类", security = @SecurityRequirement(name = "bearerAuth"))
    List<CategoryResponse> list(@Parameter(hidden = true) @AuthenticationPrincipal Jwt principal,
                                @PathVariable("ledgerId") String ledgerId) {
        return service.list(Long.parseLong(principal.getSubject()), LedgerRequestFields.parsePositiveId(ledgerId)).stream()
                .map(CategoryResponse::new)
                .collect(Collectors.toList());
    }

    static final class CreateCategoryRequest {

        @NotBlank
        @CodePointLength(max = 100)
        private final String name;

        @NotNull
        private final LedgerCategoryType type;

        @JsonCreator
        CreateCategoryRequest(@JsonProperty("name") @Schema(implementation = String.class, example = "餐饮", maxLength = 100)
                              JsonNode name,
                              @JsonProperty("type") @Schema(implementation = LedgerCategoryType.class, example = "EXPENSE")
                              JsonNode type) {
            this.name = LedgerRequestFields.normalizeName(name);
            this.type = type != null && type.isTextual() ? LedgerCategoryType.valueOf(type.textValue()) : null;
        }
    }

    @Getter
    static final class CategoryResponse {

        private final String id;
        private final String ledgerId;
        private final String name;
        private final LedgerCategoryType type;

        CategoryResponse(LedgerCategory category) {
            this.id = category.getId().toString();
            this.ledgerId = Long.toString(category.getLedgerId());
            this.name = category.getName();
            this.type = category.getType();
        }
    }
}
