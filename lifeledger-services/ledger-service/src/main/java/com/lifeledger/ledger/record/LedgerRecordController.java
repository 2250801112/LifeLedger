package com.lifeledger.ledger.record;

import com.lifeledger.ledger.http.LedgerRequestFields;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
class LedgerRecordController {

    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{1,128}");

    private final LedgerRecordService service;

    @PostMapping(path = "/ledgers/{ledgerId}/records", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "新增流水")
    RecordResponse create(@Parameter(hidden = true) @AuthenticationPrincipal Jwt user,
                          @PathVariable("ledgerId") String ledgerId,
                          @Parameter(required = true) @RequestHeader(value = "Idempotency-Key", required = false) String key,
                          @RequestBody RecordRequest request) {
        if (key == null || !KEY.matcher(key).matches() || request.getVersion() != null) {
            throw RecordRequest.invalid();
        }
        return service.create(Long.parseLong(user.getSubject()), LedgerRequestFields.parsePositiveId(ledgerId), key, request);
    }

    @GetMapping("/ledgers/{ledgerId}/records")
    @Operation(summary = "查询流水")
    List<RecordResponse> list(@Parameter(hidden = true) @AuthenticationPrincipal Jwt user,
                              @PathVariable("ledgerId") String ledgerId,
                              @RequestParam(value = "accountId", required = false) String accountId,
                              @RequestParam(value = "categoryId", required = false) String categoryId,
                              @RequestParam(value = "type", required = false) String type,
                              @RequestParam(value = "from", required = false) String from,
                              @RequestParam(value = "to", required = false) String to) {
        LocalDateTime start = from == null ? null : RecordRequest.parseTime(from);
        LocalDateTime end = to == null ? null : RecordRequest.parseTime(to);
        if (start != null && end != null && !start.isBefore(end)) {
            throw RecordRequest.invalid();
        }
        return service.list(Long.parseLong(user.getSubject()), LedgerRequestFields.parsePositiveId(ledgerId),
                accountId == null ? null : LedgerRequestFields.parsePositiveId(accountId),
                categoryId == null ? null : LedgerRequestFields.parsePositiveId(categoryId),
                type == null ? null : RecordRequest.parseType(type), start, end);
    }

    @PutMapping(path = "/records/{recordId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "修改流水")
    RecordResponse update(@Parameter(hidden = true) @AuthenticationPrincipal Jwt user,
                          @PathVariable("recordId") String recordId, @RequestBody RecordRequest request) {
        if (request.getVersion() == null) {
            throw RecordRequest.invalid();
        }
        return service.update(Long.parseLong(user.getSubject()), LedgerRequestFields.parsePositiveId(recordId),
                request, request.getVersion());
    }

    @DeleteMapping("/records/{recordId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "删除流水")
    void delete(@Parameter(hidden = true) @AuthenticationPrincipal Jwt user,
                @PathVariable("recordId") String recordId,
                @Parameter(required = true) @RequestParam(value = "version", required = false) String version) {
        if (version == null) {
            throw RecordRequest.invalid();
        }
        long number = LedgerRequestFields.parsePositiveId(version);
        if (number > Integer.MAX_VALUE) {
            throw RecordRequest.invalid();
        }
        service.delete(Long.parseLong(user.getSubject()), LedgerRequestFields.parsePositiveId(recordId), (int) number);
    }
}
