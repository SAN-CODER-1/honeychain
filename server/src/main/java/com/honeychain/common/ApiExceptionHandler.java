package com.honeychain.common;

import com.honeychain.ratelimit.RateLimitDecision;
import com.honeychain.ratelimit.RateLimitExceededException;
import java.sql.SQLException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /** RAISE EXCEPTION messages from the SQL functions (SQLSTATE P0001) become 422 responses. */
    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Map<String, String>> handleDb(DataAccessException e) {
        Throwable root = NestedExceptionUtils.getMostSpecificCause(e);
        if (root instanceof SQLException sql && "P0001".equals(sql.getSQLState())) {
            String msg = String.valueOf(sql.getMessage()).lines().findFirst().orElse("Request rejected");
            if (msg.startsWith("ERROR: ")) {
                msg = msg.substring(7);
            }
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(Map.of("error", msg));
        }
        log.error("Database error", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("error", "Database error"));
    }

    /** Bean-validation failures at the API boundary stay in the same {"error": ...} shape. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<Map<String, String>> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .orElse("Invalid request");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", message));
    }

    /** Per-device ingest limits are checked after device authentication inside the service. */
    @ExceptionHandler(RateLimitExceededException.class)
    ResponseEntity<Map<String, String>> handleRateLimit(RateLimitExceededException e) {
        RateLimitDecision decision = e.decision();
        return ResponseEntity.status(429)
                .header("Retry-After", Long.toString(decision.resetSeconds()))
                .header("RateLimit-Limit", Integer.toString(decision.limit()))
                .header("RateLimit-Remaining", Integer.toString(decision.remaining()))
                .header("RateLimit-Reset", Long.toString(decision.resetSeconds()))
                .body(Map.of("error", "Too many requests. Please retry later."));
    }

    /** Includes the 400s raised for bad ISO instants/limits and 404s for foreign hive IDs. */
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> handleStatus(ResponseStatusException e) {
        String message = e.getReason() == null || e.getReason().isBlank()
                ? "Request rejected"
                : e.getReason();
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("error", message));
    }
}