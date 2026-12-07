package com.lifeledger.notification.inbox;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/v1/notifications")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
class NotificationController {

    private static final Pattern ID = Pattern.compile("[1-9][0-9]{0,18}");
    private final NotificationInbox inbox;

    @GetMapping
    @Operation(summary = "查询站内预算提醒", description = "按接收顺序倒序，最多返回 50 条。用最后一条 ID 查询下一页。")
    List<NotificationInbox.Notice> list(@Parameter(hidden = true) @AuthenticationPrincipal Jwt user,
                                        @RequestParam(value = "beforeId", required = false) String beforeId) {
        return inbox.list(Long.parseLong(user.getSubject()), beforeId == null ? null : positiveId(beforeId));
    }

    @PatchMapping("/{notificationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "将一条预算提醒标记为已读")
    void read(@Parameter(hidden = true) @AuthenticationPrincipal Jwt user,
              @PathVariable("notificationId") String notificationId) {
        inbox.markRead(Long.parseLong(user.getSubject()), positiveId(notificationId));
    }

    private static long positiveId(String id) {
        if (!ID.matcher(id).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        }
        try {
            return Long.parseLong(id);
        } catch (NumberFormatException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", invalid);
        }
    }
}
