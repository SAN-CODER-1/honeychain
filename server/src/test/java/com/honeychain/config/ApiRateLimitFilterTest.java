package com.honeychain.config;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ApiRateLimitFilterTest {

    @Test
    void allowsIngestUpToLimitThenReturns429() throws Exception {
        ApiRateLimitFilter filter = new ApiRateLimitFilter();
        AtomicInteger calls = new AtomicInteger();
        FilterChain chain = (req, res) -> calls.incrementAndGet();

        int status = 200;
        for (int i = 0; i < 601; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/ingest/readings");
            request.setRemoteAddr("203.0.113.10");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, chain);
            status = response.getStatus();
        }

        assertThat(calls.get()).isEqualTo(600);
        assertThat(status).isEqualTo(429);
    }

    @Test
    void publicEndpointLimitIsPerClientAddress() throws Exception {
        ApiRateLimitFilter filter = new ApiRateLimitFilter();
        FilterChain chain = (req, res) -> { };
        int lastStatus = 200;
        for (int i = 0; i < 121; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/public/verify/ABC");
            request.setRemoteAddr("203.0.113.11");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, chain);
            lastStatus = response.getStatus();
        }
        MockHttpServletRequest other = new MockHttpServletRequest("GET", "/api/public/verify/ABC");
        other.setRemoteAddr("203.0.113.12");
        MockHttpServletResponse otherResponse = new MockHttpServletResponse();
        filter.doFilter(other, otherResponse, chain);

        assertThat(lastStatus).isEqualTo(429);
        assertThat(otherResponse.getStatus()).isEqualTo(200);
    }

    @Test
    void authenticatedApiRoutesAreNotAffected() throws Exception {
        ApiRateLimitFilter filter = new ApiRateLimitFilter();
        FilterChain chain = (req, res) -> { };
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/hives");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        assertThat(response.getStatus()).isEqualTo(200);
    }
}
