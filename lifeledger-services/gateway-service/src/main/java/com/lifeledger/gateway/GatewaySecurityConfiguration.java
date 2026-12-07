package com.lifeledger.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher.MatchResult;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

@Configuration(proxyBeanMethods = false)
@EnableWebFluxSecurity
class GatewaySecurityConfiguration {

    private static final String AUDIENCE = "lifeledger-api";
    private static final Pattern USER_ID = Pattern.compile("[1-9][0-9]{0,18}");

    @Bean
    SecurityWebFilterChain businessSecurity(ServerHttpSecurity http, ObjectMapper json) {
        ServerAuthenticationEntryPoint unauthorized = (exchange, error) -> unauthorized(exchange, json);
        return http.securityMatcher(exchange -> GatewayRoutes.requiresAuthentication(exchange)
                        ? MatchResult.match() : MatchResult.notMatch())
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .csrf().disable()
                .requestCache().disable()
                .authorizeExchange(exchanges -> exchanges.anyExchange().authenticated())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(unauthorized))
                .oauth2ResourceServer(resourceServer -> resourceServer.authenticationEntryPoint(unauthorized).jwt())
                .build();
    }

    @Bean
    ReactiveJwtDecoder gatewayJwtDecoder(
            @Value("${spring.security.oauth2.resourceserver.jwt.public-key-location}") Resource publicKey,
            @Value("${lifeledger.jwt.issuer}") String issuer) throws IOException {
        NimbusReactiveJwtDecoder decoder;
        try (InputStream key = publicKey.getInputStream()) {
            decoder = NimbusReactiveJwtDecoder.withPublicKey(RsaKeyConverters.x509().convert(key)).build();
        }
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new JwtClaimValidator<List<String>>(JwtClaimNames.AUD,
                        audiences -> audiences != null && audiences.contains(AUDIENCE)),
                new JwtClaimValidator<Instant>(JwtClaimNames.EXP, Objects::nonNull),
                new JwtClaimValidator<String>(JwtClaimNames.SUB, GatewaySecurityConfiguration::isUserId)));
        return decoder;
    }

    private static boolean isUserId(String subject) {
        if (subject == null || !USER_ID.matcher(subject).matches()) {
            return false;
        }
        try {
            Long.parseLong(subject);
            return true;
        } catch (NumberFormatException error) {
            return false;
        }
    }

    private static Mono<Void> unauthorized(ServerWebExchange exchange, ObjectMapper json) {
        var response = exchange.getResponse();
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        Map<String, String> body = Map.of(
                "code", "UNAUTHENTICATED", "message", "A valid access token is required",
                "requestId", GatewayRequestIdFilter.requestId(exchange));
        return response.writeWith(Mono.fromCallable(() -> response.bufferFactory().wrap(json.writeValueAsBytes(body))));
    }
}
