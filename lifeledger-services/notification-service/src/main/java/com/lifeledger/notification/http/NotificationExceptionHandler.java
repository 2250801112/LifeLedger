package com.lifeledger.notification.http;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@RestControllerAdvice
class NotificationExceptionHandler {

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiError> requestError(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatus())
                .body(new ApiError(error.getReason(), error.getStatus().getReasonPhrase()));
    }

    @ExceptionHandler({DataAccessResourceFailureException.class, TransientDataAccessResourceException.class,
            RecoverableDataAccessException.class, CannotCreateTransactionException.class})
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    ApiError databaseUnavailable() {
        ApiError error = new ApiError("DEPENDENCY_UNAVAILABLE", "Notification database is temporarily unavailable");
        log.warn("Notification database unavailable, requestId={}", error.getRequestId());
        return error;
    }
}
