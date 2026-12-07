package com.lifeledger.analysis.http;

import lombok.Getter;
import org.slf4j.MDC;

@Getter
public final class ApiError {

    private final String code;
    private final String message;
    private final String requestId;

    public ApiError(String code, String message) {
        this.code = code;
        this.message = message;
        this.requestId = MDC.get("requestId");
    }
}
