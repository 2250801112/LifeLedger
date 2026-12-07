package com.lifeledger.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.web.WebProperties;
import org.springframework.boot.autoconfigure.web.reactive.error.AbstractErrorWebExceptionHandler;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.web.reactive.error.ErrorAttributes;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerCodecConfigurer;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.RequestPredicates;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;

import java.util.Map;

@Component
@Order(-1)
class GatewayErrorHandler extends AbstractErrorWebExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GatewayErrorHandler.class);

    GatewayErrorHandler(ErrorAttributes errors, WebProperties web, ApplicationContext context,
                        ServerCodecConfigurer codecs) {
        super(errors, web.getResources(), context);
        setMessageReaders(codecs.getReaders());
        setMessageWriters(codecs.getWriters());
    }

    @Override
    protected RouterFunction<ServerResponse> getRoutingFunction(ErrorAttributes errors) {
        return RouterFunctions.route(RequestPredicates.all(), this::renderError);
    }

    private Mono<ServerResponse> renderError(ServerRequest request) {
        Map<String, Object> attributes = getErrorAttributes(request, ErrorAttributeOptions.defaults());
        HttpStatus status = HttpStatus.valueOf((int) attributes.get("status"));
        String requestId = GatewayRequestIdFilter.requestId(request.exchange());
        if (status == HttpStatus.GATEWAY_TIMEOUT || status == HttpStatus.SERVICE_UNAVAILABLE) {
            return errorResponse(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE",
                    "An upstream service is unavailable", requestId);
        }
        return errorResponse(status, status.name(), status.getReasonPhrase(), requestId);
    }

    @Override
    protected void logError(ServerRequest request, ServerResponse response, Throwable error) {
        if (response.statusCode() == HttpStatus.SERVICE_UNAVAILABLE) {
            LOG.warn("Upstream unavailable for request {}", GatewayRequestIdFilter.requestId(request.exchange()));
            return;
        }
        super.logError(request, response, error);
    }

    private static Mono<ServerResponse> errorResponse(HttpStatus status, String code, String message, String requestId) {
        return ServerResponse.status(status).contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("code", code, "message", message, "requestId", requestId));
    }
}
