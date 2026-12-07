package com.lifeledger.user.auth;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.autoconfigure.security.servlet.EndpointRequest;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.web.SecurityFilterChain;

import java.io.IOException;
import java.io.InputStream;

@Configuration(proxyBeanMethods = false)
class AuthConfiguration {

    @Bean
    SecurityFilterChain authRoutes(HttpSecurity http,
                                    @Value("${springdoc.api-docs.enabled}") boolean apiDocsEnabled) throws Exception {
        // Refresh requires a JSON POST and a SameSite=Strict cookie. The service does not allow cross-origin requests.
        http.csrf().disable()
                .logout().disable()
                .sessionManagement().sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                .and().authorizeHttpRequests(requests -> {
                    requests.requestMatchers(EndpointRequest.to(HealthEndpoint.class)).permitAll();
                    requests.mvcMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                            "/api/v1/auth/refresh").permitAll();
                    if (apiDocsEnabled) {
                        requests.mvcMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**")
                                .permitAll();
                    }
                    requests.anyRequest().denyAll();
                });
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    JwtEncoder jwtEncoder(@Value("${lifeledger.jwt.private-key-location}") Resource privateKey,
                          @Value("${lifeledger.jwt.public-key-location}") Resource publicKey) throws IOException {
        try (InputStream privateKeyPem = privateKey.getInputStream(); InputStream publicKeyPem = publicKey.getInputStream()) {
            RSAKey key = new RSAKey.Builder(RsaKeyConverters.x509().convert(publicKeyPem))
                    .privateKey(RsaKeyConverters.pkcs8().convert(privateKeyPem))
                    .build();
            return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
        }
    }
}
