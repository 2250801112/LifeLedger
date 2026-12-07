package com.lifeledger.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.netty.channel.AbortedException;
import reactor.netty.http.client.PrematureCloseException;

import java.net.ConnectException;
import java.net.URI;
import java.util.Set;
import java.util.regex.Pattern;

@Configuration(proxyBeanMethods = false)
class GatewayRoutes {

    private static final String LEDGERS = "/api/v1/ledgers";
    private static final Pattern LEDGER_COLLECTIONS = Pattern.compile(LEDGERS + "/[^/]+/(accounts|categories|records)");
    private static final Pattern IMPORT_UPLOAD = Pattern.compile(LEDGERS + "/[^/]+/imports");
    private static final Pattern IMPORT_WRITE = Pattern.compile("/api/v1/imports/[^/]+/(confirm|retry)");
    private static final Pattern IMPORT_READ = Pattern.compile("/api/v1/imports/[^/]+(?:/preview)?");
    private static final Pattern RECORD = Pattern.compile("/api/v1/records/[^/]+");
    private static final Pattern REPORT = Pattern.compile(LEDGERS + "/[^/]+/(overview|statistics)");
    private static final Pattern BUDGETS = Pattern.compile(LEDGERS + "/[^/]+/budgets");
    private static final Pattern BUDGET = Pattern.compile(LEDGERS + "/[^/]+/budgets/[^/]+");
    private static final String NOTIFICATIONS = "/api/v1/notifications";
    private static final Pattern NOTIFICATION = Pattern.compile(NOTIFICATIONS + "/[^/]+");
    private static final Set<String> AUTH_PATHS = Set.of(
            "/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/refresh");

    @Bean
    HttpClientCustomizer disableUpstreamRetry() {
        // A connection can drop after the upstream has already committed a write.
        return client -> client.disableRetry(true);
    }

    @Bean
    RouteLocator businessRoutes(RouteLocatorBuilder builder,
                                @Value("${lifeledger.gateway.user-uri}") URI userUri,
                                @Value("${lifeledger.gateway.ledger-uri}") URI ledgerUri,
                                @Value("${lifeledger.gateway.analysis-uri}") URI analysisUri,
                                @Value("${lifeledger.gateway.notification-uri}") URI notificationUri) {
        return builder.routes()
                .route("user-auth", route -> route.predicate(GatewayRoutes::isAuthRequest)
                        .filters(filters -> filters.filter(GatewayRoutes::mapUpstreamFailure)).uri(userUri))
                .route("ledger", route -> route.predicate(GatewayRoutes::isLedgerRequest)
                        .filters(filters -> filters.filter(GatewayRoutes::mapUpstreamFailure)).uri(ledgerUri))
                .route("analysis", route -> route.predicate(GatewayRoutes::isAnalysisRequest)
                        .filters(filters -> filters.filter(GatewayRoutes::mapUpstreamFailure)).uri(analysisUri))
                .route("notification", route -> route.predicate(GatewayRoutes::isNotificationRequest)
                        .filters(filters -> filters.filter(GatewayRoutes::mapUpstreamFailure)).uri(notificationUri))
                .build();
    }

    private static Mono<Void> mapUpstreamFailure(ServerWebExchange exchange, GatewayFilterChain chain) {
        // Classify upstream disconnects before WebFlux handles exceptions from either connection.
        return chain.filter(exchange).onErrorMap(error -> error instanceof ConnectException
                        || error instanceof PrematureCloseException
                        || (error instanceof AbortedException && AbortedException.isConnectionReset(error)),
                error -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, null, error));
    }

    private static boolean isAuthRequest(ServerWebExchange exchange) {
        return exchange.getRequest().getMethod() == HttpMethod.POST
                && AUTH_PATHS.contains(exchange.getRequest().getPath().value());
    }

    static boolean isLedgerRequest(ServerWebExchange exchange) {
        HttpMethod method = exchange.getRequest().getMethod();
        String path = exchange.getRequest().getPath().value();
        return ((method == HttpMethod.GET || method == HttpMethod.POST)
                && (LEDGERS.equals(path) || LEDGER_COLLECTIONS.matcher(path).matches()))
                || (method == HttpMethod.PUT || method == HttpMethod.DELETE) && RECORD.matcher(path).matches()
                || method == HttpMethod.POST && (IMPORT_UPLOAD.matcher(path).matches() || IMPORT_WRITE.matcher(path).matches())
                || method == HttpMethod.GET && IMPORT_READ.matcher(path).matches();
    }

    static boolean requiresAuthentication(ServerWebExchange exchange) {
        return isLedgerRequest(exchange) || isAnalysisRequest(exchange) || isNotificationRequest(exchange);
    }

    private static boolean isAnalysisRequest(ServerWebExchange exchange) {
        HttpMethod method = exchange.getRequest().getMethod();
        String path = exchange.getRequest().getPath().value();
        return method == HttpMethod.GET && REPORT.matcher(path).matches()
                || (method == HttpMethod.GET || method == HttpMethod.POST) && BUDGETS.matcher(path).matches()
                || method == HttpMethod.PUT && BUDGET.matcher(path).matches();
    }

    private static boolean isNotificationRequest(ServerWebExchange exchange) {
        HttpMethod method = exchange.getRequest().getMethod();
        String path = exchange.getRequest().getPath().value();
        return method == HttpMethod.GET && NOTIFICATIONS.equals(path)
                || method == HttpMethod.PATCH && NOTIFICATION.matcher(path).matches();
    }
}
