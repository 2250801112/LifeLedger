package com.lifeledger.notification.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lifeledger.notification.http.ApiError;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.autoconfigure.security.servlet.EndpointRequest;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;

import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

@Configuration(proxyBeanMethods = false)
class NotificationSecurityConfiguration {

    private static final String AUDIENCE = "lifeledger-api";
    private static final Pattern USER_ID = Pattern.compile("[1-9][0-9]{0,18}");

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, ObjectMapper json,
                                    @Value("${springdoc.api-docs.enabled}") boolean apiDocsEnabled) throws Exception {
        AuthenticationEntryPoint unauthorized = (request, response, error) -> {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            json.writeValue(response.getOutputStream(), new ApiError("UNAUTHENTICATED", "A valid access token is required"));
        };

        // Authentication uses the Authorization header and never uses browser sessions or cookies.
        http.csrf().disable()
                .sessionManagement().sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                .and().authorizeHttpRequests(requests -> {
                    requests.requestMatchers(EndpointRequest.to(HealthEndpoint.class)).permitAll();
                    if (apiDocsEnabled) {
                        requests.mvcMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**")
                                .permitAll();
                    }
                    requests.anyRequest().authenticated();
                })
                .exceptionHandling(errors -> errors.authenticationEntryPoint(unauthorized))
                .oauth2ResourceServer(resourceServer -> resourceServer.authenticationEntryPoint(unauthorized).jwt());
        return http.build();
    }

    @Bean
    JwtDecoder notificationJwtDecoder(
            @Value("${spring.security.oauth2.resourceserver.jwt.public-key-location}") Resource publicKey,
            @Value("${lifeledger.jwt.issuer}") String issuer) throws IOException {
        NimbusJwtDecoder decoder;
        try (InputStream key = publicKey.getInputStream()) {
            decoder = NimbusJwtDecoder.withPublicKey(RsaKeyConverters.x509().convert(key)).build();
        }
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new JwtClaimValidator<List<String>>(JwtClaimNames.AUD,
                        audiences -> audiences != null && audiences.contains(AUDIENCE)),
                new JwtClaimValidator<Instant>(JwtClaimNames.EXP, Objects::nonNull),
                new JwtClaimValidator<String>(JwtClaimNames.SUB, NotificationSecurityConfiguration::isUserId)));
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
}
