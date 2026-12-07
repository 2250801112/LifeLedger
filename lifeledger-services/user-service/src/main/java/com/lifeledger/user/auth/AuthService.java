package com.lifeledger.user.auth;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

@Service
class AuthService {

    private static final Duration ACCESS_LIFETIME = Duration.ofMinutes(15);
    static final Duration REFRESH_LIFETIME = Duration.ofDays(30);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserAccountMapper accounts;
    private final RefreshTokenMapper refreshTokens;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;
    private final String issuer;

    AuthService(UserAccountMapper accounts, RefreshTokenMapper refreshTokens, PasswordEncoder passwordEncoder,
                JwtEncoder jwtEncoder, @Value("${lifeledger.jwt.issuer}") String issuer) {
        this.accounts = accounts;
        this.refreshTokens = refreshTokens;
        this.passwordEncoder = passwordEncoder;
        this.jwtEncoder = jwtEncoder;
        this.issuer = issuer;
    }

    UserAccount register(String username, String password) {
        UserAccount account = new UserAccount(username, passwordEncoder.encode(password));
        try {
            accounts.insert(account);
        } catch (DuplicateKeyException error) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "USERNAME_TAKEN", error);
        }
        return account;
    }

    @Transactional
    public Session login(String username, String password) {
        UserAccount account = accounts.selectOne(Wrappers.<UserAccount>lambdaQuery().eq(UserAccount::getUsername, username));
        if (account == null || !passwordEncoder.matches(password, account.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
        }
        return issueSession(account.getId());
    }

    @Transactional
    public Session refresh(String refreshToken) {
        String tokenHash = hash(refreshToken);
        Long userId = refreshTokens.lockActiveOwner(tokenHash);
        if (userId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
        }
        refreshTokens.revoke(tokenHash);
        return issueSession(userId);
    }

    private Session issueSession(long userId) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(issuer).subject(Long.toString(userId))
                .audience(List.of("lifeledger-api")).id(UUID.randomUUID().toString())
                .issuedAt(now).expiresAt(now.plus(ACCESS_LIFETIME)).build();
        String accessToken = jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims))
                .getTokenValue();
        byte[] entropy = new byte[32];
        RANDOM.nextBytes(entropy);
        String refreshToken = Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
        refreshTokens.insert(hash(refreshToken), userId, REFRESH_LIFETIME.toDays());
        return new Session(accessToken, ACCESS_LIFETIME.toSeconds(), refreshToken);
    }

    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
            return String.format("%064x", new BigInteger(1, digest));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }

    @Getter
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    static final class Session {
        private final String accessToken;
        private final long expiresIn;
        private final String refreshToken;
    }
}
