package com.honeychain.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.honeychain.ratelimit.RateLimitDecision;
import com.honeychain.ratelimit.RateLimitExceededException;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class ApiExceptionHandlerTest {

    @Test
    void perDeviceRateLimitBecomesStandard429Response() {
        ApiExceptionHandler handler = new ApiExceptionHandler();
        ResponseEntity<java.util.Map<String, String>> response = handler.handleRateLimit(
                new RateLimitExceededException(RateLimitDecision.rejected(60, 17)));

        assertThat(response.getStatusCode().value()).isEqualTo(429);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("17");
        assertThat(response.getHeaders().getFirst("RateLimit-Limit")).isEqualTo("60");
        assertThat(response.getHeaders().getFirst("RateLimit-Remaining")).isEqualTo("0");
        assertThat(response.getHeaders().getFirst("RateLimit-Reset")).isEqualTo("17");
        assertThat(response.getBody()).containsEntry("error", "Too many requests. Please retry later.");
    }
}
