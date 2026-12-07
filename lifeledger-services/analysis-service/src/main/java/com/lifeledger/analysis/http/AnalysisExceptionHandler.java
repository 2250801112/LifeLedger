package com.lifeledger.analysis.http;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
@Slf4j
class AnalysisExceptionHandler {

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiError> requestError(ResponseStatusException error) {
        ApiError response = new ApiError(error.getReason(), error.getStatus().getReasonPhrase());
        if ("DEPENDENCY_UNAVAILABLE".equals(error.getReason())) {
            log.warn("Ledger access temporarily unavailable, requestId={}", response.getRequestId());
        }
        return ResponseEntity.status(error.getStatus()).body(response);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ApiError invalidBody() {
        return new ApiError("INVALID_REQUEST", "Request body must match the API contract");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    @ResponseStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
    ApiError unsupportedMediaType() {
        return new ApiError("UNSUPPORTED_MEDIA_TYPE", "Send a JSON request body");
    }

    @ExceptionHandler({DataAccessResourceFailureException.class, TransientDataAccessResourceException.class,
            RecoverableDataAccessException.class, CannotCreateTransactionException.class})
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    ApiError databaseUnavailable() {
        ApiError error = new ApiError("DEPENDENCY_UNAVAILABLE", "Analysis database is temporarily unavailable");
        log.warn("Analysis database unavailable, requestId={}", error.getRequestId());
        return error;
    }
}
