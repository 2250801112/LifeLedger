package com.lifeledger.user.auth;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.hibernate.validator.constraints.CodePointLength;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import javax.validation.Valid;
import javax.validation.constraints.AssertTrue;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Pattern;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    private static final String REFRESH_COOKIE = "lifeledger_refresh";

    private final AuthService service;
    private final boolean secureCookie;

    AuthController(AuthService service, @Value("${lifeledger.auth.secure-cookie}") boolean secureCookie) {
        this.service = service;
        this.secureCookie = secureCookie;
    }

    @PostMapping(path = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "注册账号")
    AccountResponse register(@Valid @RequestBody Credentials request) {
        UserAccount account = service.register(request.normalizedUsername(), request.password);
        return new AccountResponse(account.getId().toString(), account.getUsername());
    }

    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "登录并获取访问令牌")
    ResponseEntity<AccessResponse> login(@Valid @RequestBody Credentials request) {
        return respond(service.login(request.normalizedUsername(), request.password));
    }

    @PostMapping(path = "/refresh", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "轮换刷新令牌并签发新的访问令牌",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(type = "object"),
                    examples = @ExampleObject(value = "{}"))))
    ResponseEntity<AccessResponse> refresh(@Parameter(hidden = true)
                                           @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken) {
        if (refreshToken == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
        }
        return respond(service.refresh(refreshToken));
    }

    private ResponseEntity<AccessResponse> respond(AuthService.Session session) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, session.getRefreshToken())
                .httpOnly(true).secure(secureCookie).sameSite("Strict").path("/api/v1/auth")
                .maxAge(AuthService.REFRESH_LIFETIME).build();
        AccessResponse response = new AccessResponse(session.getAccessToken(), session.getExpiresIn());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(response);
    }

    static final class Credentials {
        @NotBlank
        @Pattern(regexp = "[A-Za-z0-9_]{3,32}")
        private final String username;

        @NotBlank
        @CodePointLength(min = 10)
        private final String password;

        @JsonCreator
        Credentials(@JsonProperty("username") @Schema(implementation = String.class, example = "ledger_user") JsonNode username,
                    @JsonProperty("password") @Schema(implementation = String.class, format = "password") JsonNode password) {
            this.username = username == null ? null : username.textValue();
            this.password = password == null ? null : password.textValue();
        }

        private String normalizedUsername() {
            return username.toLowerCase(Locale.ROOT);
        }

        @JsonIgnore
        @AssertTrue(message = "password must be valid UTF-8 and fit within 72 bytes")
        public boolean isPasswordWithinBcryptLimit() {
            return password == null || (StandardCharsets.UTF_8.newEncoder().canEncode(password)
                    && password.getBytes(StandardCharsets.UTF_8).length <= 72);
        }
    }

    @Getter
    @RequiredArgsConstructor
    static final class AccountResponse {
        private final String id;
        private final String username;
    }

    @Getter
    @RequiredArgsConstructor
    static final class AccessResponse {
        private final String accessToken;
        private final long expiresIn;
    }
}
