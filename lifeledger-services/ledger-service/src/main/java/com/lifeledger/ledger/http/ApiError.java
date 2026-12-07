package com.lifeledger.ledger.http;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.slf4j.MDC;

import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public final class ApiError {

    private final String code;
    private final String message;
    private final String requestId;
    private final Map<String, String> fieldErrors;

    public ApiError(String code, String message) {
        this(code, message, null);
    }

    ApiError(String code, String message, Map<String, String> fieldErrors) {
        this.code = code;
        this.message = message;
        this.requestId = MDC.get("requestId");
        this.fieldErrors = fieldErrors;
    }

    public String getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public String getRequestId() {
        return requestId;
    }

    public Map<String, String> getFieldErrors() {
        return fieldErrors;
    }
}
