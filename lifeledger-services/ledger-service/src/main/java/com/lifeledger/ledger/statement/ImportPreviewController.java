package com.lifeledger.ledger.statement;

import com.lifeledger.ledger.http.LedgerRequestFields;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Profile("imports")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
class ImportPreviewController {

    private final ImportPreviewService service;
    private final ImportExecutionService execution;

    @PostMapping(path = "/ledgers/{ledgerId}/imports", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "上传 CSV 账单")
    ImportTask.Response upload(@Parameter(hidden = true) @AuthenticationPrincipal Jwt user,
                               @PathVariable("ledgerId") String ledgerId, @RequestPart("file") MultipartFile file) {
        return service.upload(Long.parseLong(user.getSubject()), LedgerRequestFields.parsePositiveId(ledgerId), file);
    }

    @GetMapping("/imports/{taskId}")
    @Operation(summary = "查询导入任务状态")
    ImportTask.Response status(@Parameter(hidden = true) @AuthenticationPrincipal Jwt user,
                               @PathVariable("taskId") String taskId) {
        return service.status(Long.parseLong(user.getSubject()), LedgerRequestFields.parsePositiveId(taskId));
    }

    @GetMapping("/imports/{taskId}/preview")
    @Operation(summary = "查询 CSV 预览")
    List<ImportPreviewService.PreviewRow> preview(@Parameter(hidden = true) @AuthenticationPrincipal Jwt user,
                                                  @PathVariable("taskId") String taskId) {
        return service.preview(Long.parseLong(user.getSubject()), LedgerRequestFields.parsePositiveId(taskId));
    }

    @PostMapping(path = "/imports/{taskId}/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "确认选中的 CSV 行入账")
    ImportTask.Response confirm(@Parameter(hidden = true) @AuthenticationPrincipal Jwt user,
                                @PathVariable("taskId") String taskId, @RequestBody ImportSelection selection) {
        return execution.confirm(Long.parseLong(user.getSubject()), LedgerRequestFields.parsePositiveId(taskId), selection);
    }

    @PostMapping(path = "/imports/{taskId}/retry", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "修正并重试失败的 CSV 行")
    ImportTask.Response retry(@Parameter(hidden = true) @AuthenticationPrincipal Jwt user,
                              @PathVariable("taskId") String taskId, @RequestBody ImportSelection selection) {
        return execution.retry(Long.parseLong(user.getSubject()), LedgerRequestFields.parsePositiveId(taskId), selection);
    }
}
