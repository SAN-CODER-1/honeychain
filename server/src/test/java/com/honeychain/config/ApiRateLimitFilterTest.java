package com.honeychain.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.honeychain.ratelimit.RateLimitProperties;
import com.honeychain.ratelimit.RateLimitService;
import jakarta.servlet.FilterChain;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class ApiRateLimitFilterTest {

    private RateLimitProperties properties;
    private ApiRateLimitFilter filter;
    private final AtomicInteger calls = new AtomicInteger();

    @BeforeEach
    void setUp() {
        properties = new RateLimitProperties();
        properties.setPublicPerIp(2);
        properties.setProvisioningPerIp(2);
        properties.setIngestPerIp(3);
        properties.setReadsPerUser(2);
        properties.setMutationsPerUser(2);
        properties.setSensitiveMutationsPerUser(1);
        properties.setWindowSeconds(60);
        // No Redis: exercises the local fallback path; Redis path is covered by RateLimitServiceTest.
        filter = new ApiRateLimitFilter(new RateLimitService(null, properties), properties);
        calls.set(0);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private FilterChain countingChain() {
        return (req, res) -> calls.incrementAndGet();
    }

    private MockHttpServletResponse request(String method, String uri, String remoteAddr) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setRemoteAddr(remoteAddr);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, countingChain());
        return response;
    }

    private void authenticate(String user) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    @Test
    void publicEndpointAllowsUpToLimitThenReturns429WithStandardHeaders() throws Exception {
        assertThat(request("GET", "/api/public/verify/ABC", "203.0.113.11").getStatus()).isEqualTo(200);
        MockHttpServletResponse second = request("GET", "/api/public/verify/ABC", "203.0.113.11");
        assertThat(second.getStatus()).isEqualTo(200);
        assertThat(second.getHeader("RateLimit-Limit")).isEqualTo("2");
        assertThat(second.getHeader("RateLimit-Remaining")).isEqualTo("0");
        assertThat(Long.parseLong(second.getHeader("RateLimit-Reset"))).isPositive();

        MockHttpServletResponse third = request("GET", "/api/public/verify/ABC", "203.0.113.11");
        assertThat(third.getStatus()).isEqualTo(429);
        assertThat(third.getHeader("Retry-After")).isNotBlank();
        assertThat(third.getHeader("RateLimit-Limit")).isEqualTo("2");
        assertThat(third.getHeader("RateLimit-Remaining")).isEqualTo("0");
        assertThat(third.getContentAsString()).contains("Too many requests");
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void publicEndpointLimitIsPerClientAddress() throws Exception {
        for (int i = 0; i < 2; i++) {
            assertThat(request("GET", "/api/public/verify/ABC", "203.0.113.11").getStatus()).isEqualTo(200);
        }
        assertThat(request("GET", "/api/public/verify/ABC", "203.0.113.11").getStatus()).isEqualTo(429);
        assertThat(request("GET", "/api/public/verify/ABC", "203.0.113.12").getStatus()).isEqualTo(200);
    }

    @Test
    void ingestIpCeilingIsPerClientAddress() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(request("POST", "/api/ingest/readings", "203.0.113.10").getStatus()).isEqualTo(200);
        }
        assertThat(request("POST", "/api/ingest/readings", "203.0.113.10").getStatus()).isEqualTo(429);
        assertThat(request("POST", "/api/ingest/readings", "203.0.113.20").getStatus()).isEqualTo(200);
    }

    @Test
    void authenticatedReadLimitsAreIsolatedPerUser() throws Exception {
        authenticate("user-a");
        assertThat(request("GET", "/api/hives", "198.51.100.1").getStatus()).isEqualTo(200);
        assertThat(request("GET", "/api/hives", "198.51.100.1").getStatus()).isEqualTo(200);
        assertThat(request("GET", "/api/hives", "198.51.100.1").getStatus()).isEqualTo(429);

        authenticate("user-b");
        assertThat(request("GET", "/api/hives", "198.51.100.1").getStatus()).isEqualTo(200);
        assertThat(request("GET", "/api/apiaries", "198.51.100.1").getStatus()).isEqualTo(200);
        assertThat(request("GET", "/api/apiaries", "198.51.100.1").getStatus()).isEqualTo(429);
    }

    @Test
    void sensitiveMutationsHaveStricterPerUserLimitThanNormalMutations() throws Exception {
        authenticate("user-a");
        assertThat(request("POST", "/api/harvest-sessions/session-1/confirm", "198.51.100.1")
                .getStatus()).isEqualTo(200);
        assertThat(request("POST", "/api/harvest-sessions/session-1/confirm", "198.51.100.1")
                .getStatus()).isEqualTo(429);

        // A normal mutation has its own bucket (limit 2), independent of the sensitive bucket.
        assertThat(request("POST", "/api/apiaries", "198.51.100.1").getStatus()).isEqualTo(200);
        assertThat(request("POST", "/api/apiaries", "198.51.100.1").getStatus()).isEqualTo(200);
        assertThat(request("POST", "/api/apiaries", "198.51.100.1").getStatus()).isEqualTo(429);
    }

    @Test
    void provisioningHasIpLimitAndAuthenticatedClaimAlsoUsesUserLimit() throws Exception {
        for (int i = 0; i < 2; i++) {
            assertThat(request("POST", "/api/device-provisioning/bootstrap", "203.0.113.30")
                    .getStatus()).isEqualTo(200);
        }
        assertThat(request("POST", "/api/device-provisioning/bootstrap", "203.0.113.30")
                .getStatus()).isEqualTo(429);
        assertThat(request("POST", "/api/device-provisioning/bootstrap", "203.0.113.31")
                .getStatus()).isEqualTo(200);
    }

    @Test
    void untrustedPeerCannotSpoofForwardedHeadersToBypassLimits() throws Exception {
        // The direct peer is a public address, not a configured proxy, so headers must be ignored.
        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/public/verify/ABC");
            request.setRemoteAddr("203.0.113.40");
            request.addHeader("X-Forwarded-For", "198.51.100." + (i + 1));
            request.addHeader("X-Real-IP", "198.51.100." + (i + 20));
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, countingChain());
            assertThat(response.getStatus()).isEqualTo(200);
        }
        MockHttpServletRequest spoofed = new MockHttpServletRequest("GET", "/api/public/verify/ABC");
        spoofed.setRemoteAddr("203.0.113.40");
        spoofed.addHeader("X-Forwarded-For", "198.51.100.99");
        spoofed.addHeader("X-Real-IP", "198.51.100.99");
        MockHttpServletResponse rejected = new MockHttpServletResponse();
        filter.doFilter(spoofed, rejected, countingChain());
        assertThat(rejected.getStatus()).isEqualTo(429);

        // Another real client reusing the spoofed header value still gets its own bucket.
        MockHttpServletRequest other = new MockHttpServletRequest("GET", "/api/public/verify/ABC");
        other.setRemoteAddr("203.0.113.41");
        other.addHeader("X-Forwarded-For", "198.51.100.99");
        MockHttpServletResponse allowed = new MockHttpServletResponse();
        filter.doFilter(other, allowed, countingChain());
        assertThat(allowed.getStatus()).isEqualTo(200);
    }

    @Test
    void trustedProxyUsesRightmostUntrustedForwardedAddress() throws Exception {
        // 127.0.0.1 is trusted by default; clients may prepend fake entries, nginx appends the real IP.
        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest request = proxied("198.51.100." + (i + 1) + ", 203.0.113.50");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, countingChain());
            assertThat(response.getStatus()).isEqualTo(200);
        }
        // Spoofing a different left-most entry must not create a fresh bucket for the same real client.
        MockHttpServletRequest sameClientSpoof = proxied("198.51.100.200, 203.0.113.50");
        MockHttpServletResponse rejected = new MockHttpServletResponse();
        filter.doFilter(sameClientSpoof, rejected, countingChain());
        assertThat(rejected.getStatus()).isEqualTo(429);

        MockHttpServletRequest otherClient = proxied("198.51.100.1, 203.0.113.51");
        MockHttpServletResponse allowed = new MockHttpServletResponse();
        filter.doFilter(otherClient, allowed, countingChain());
        assertThat(allowed.getStatus()).isEqualTo(200);
    }

    @Test
    void trustedProxyAcceptsXRealIpWhenForwardedForIsAbsent() throws Exception {
        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/public/verify/ABC");
            request.setRemoteAddr("127.0.0.1");
            request.addHeader("X-Real-IP", "203.0.113.60");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, countingChain());
            assertThat(response.getStatus()).isEqualTo(200);
        }
        MockHttpServletRequest same = new MockHttpServletRequest("GET", "/api/public/verify/ABC");
        same.setRemoteAddr("127.0.0.1");
        same.addHeader("X-Real-IP", "203.0.113.60");
        MockHttpServletResponse rejected = new MockHttpServletResponse();
        filter.doFilter(same, rejected, countingChain());
        assertThat(rejected.getStatus()).isEqualTo(429);

        MockHttpServletRequest other = new MockHttpServletRequest("GET", "/api/public/verify/ABC");
        other.setRemoteAddr("127.0.0.1");
        other.addHeader("X-Real-IP", "203.0.113.61");
        MockHttpServletResponse allowed = new MockHttpServletResponse();
        filter.doFilter(other, allowed, countingChain());
        assertThat(allowed.getStatus()).isEqualTo(200);
    }

    @Test
    void disabledRateLimitingPassesEverythingThrough() throws Exception {
        properties.setEnabled(false);
        for (int i = 0; i < 5; i++) {
            assertThat(request("GET", "/api/public/verify/ABC", "203.0.113.70").getStatus()).isEqualTo(200);
        }
        assertThat(calls.get()).isEqualTo(5);
    }

    private static MockHttpServletRequest proxied(String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/public/verify/ABC");
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For", forwardedFor);
        return request;
    }
}
