package com.lifeledger.analysis.statistics;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.stream.StreamSupport;

@Component
class LedgerAccess {

    private static final String ACCESS = "/internal/v1/ledgers/{ledgerId}/access";
    private static final String RECORD_ORDER = "X-LifeLedger-Record-Order";
    private final RestTemplate ledger;

    LedgerAccess(RestTemplateBuilder builder, @Value("${lifeledger.analysis.ledger-uri}") String ledgerUri) {
        ledger = builder.rootUri(ledgerUri).setConnectTimeout(Duration.ofSeconds(2))
                .setReadTimeout(Duration.ofSeconds(3)).build();
    }

    void requireOwner(Jwt token, long ledgerId) {
        exchange(token, ledgerId, ACCESS, Void.class);
    }

    long recordOrder(Jwt token, long ledgerId) {
        String order = exchange(token, ledgerId, ACCESS + "?projection=true", Void.class)
                .getHeaders().getFirst(RECORD_ORDER);
        if ("pending".equals(order)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "PROJECTION_INITIALIZING");
        }
        try {
            long number = Long.parseLong(order);
            if (number >= 0) {
                return number;
            }
        } catch (NumberFormatException invalidOrder) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE", invalidOrder);
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE");
    }

    void requireExpenseCategory(Jwt token, long ledgerId, long categoryId) {
        JsonNode categories = exchange(token, ledgerId, "/api/v1/ledgers/{ledgerId}/categories", JsonNode.class).getBody();
        if (categories == null || !categories.isArray()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE");
        }
        boolean exists = StreamSupport.stream(categories.spliterator(), false)
                .anyMatch(category -> Long.toString(categoryId).equals(category.path("id").asText())
                        && "EXPENSE".equals(category.path("type").asText()));
        if (!exists) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_CATEGORY");
        }
    }

    private <T> ResponseEntity<T> exchange(Jwt token, long ledgerId, String path, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token.getTokenValue());
        headers.set("X-Request-Id", MDC.get("requestId"));
        try {
            return ledger.exchange(path, HttpMethod.GET, new HttpEntity<Void>(headers), type, ledgerId);
        } catch (HttpClientErrorException.NotFound hidden) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "NOT_FOUND");
        } catch (RestClientException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE", unavailable);
        }
    }
}
