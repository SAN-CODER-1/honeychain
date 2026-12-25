package com.honeychain.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Lightweight fixed-window rate limiting for unauthenticated/high-frequency API groups.
 * Limits are per client address and per minute. A reverse proxy may additionally
 * enforce stricter limits (e.g. Nginx limit_req).
 */
@Component
public class ApiRateLimitFilter extends OncePerRequestFilter {

    private static final long WINDOW_MS = 60_000L;
    private static final int MAX_TRACKED_CLIENTS = 10_000;

    private record Rule(String prefix, int limit) {}

    private record Window(long startMs, int count) {}

    private static final List<Rule> RULES = List.of(
            new Rule("/api/ingest/", 600),
            new Rule("/api/device-provisioning/", 60),
            new Rule("/api/public/", 120));

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        Rule rule = ruleFor(request.getRequestURI());
        if (rule == null) {
            filterChain.doFilter(request, response);
            return;
        }

        long now = System.currentTimeMillis();
        String key = rule.prefix() + "|" + clientAddress(request);
        Window window = windows.compute(key, (ignored, current) -> {
            if (current == null || now - current.startMs() >= WINDOW_MS) {
                return new Window(now, 1);
            }
            return new Window(current.startMs(), current.count() + 1);
        });

        if (window.count() > rule.limit()) {
            long retryAfterSeconds = Math.max(1L, (window.startMs() + WINDOW_MS - now + 999L) / 1000L);
            response.setStatus(429);
            response.setHeader("Retry-After", Long.toString(retryAfterSeconds));
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Too many requests. Please retry later.\"}");
            return;
        }

        if (windows.size() > MAX_TRACKED_CLIENTS) {
            windows.entrySet().removeIf(entry -> now - entry.getValue().startMs() >= WINDOW_MS);
        }
        filterChain.doFilter(request, response);
    }

    private static Rule ruleFor(String uri) {
        if (uri == null) {
            return null;
        }
        for (Rule rule : RULES) {
            if (uri.startsWith(rule.prefix())) {
                return rule;
            }
        }
        return null;
    }

    private static String clientAddress(HttpServletRequest request) {
        String remote = request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
        // Only trust X-Forwarded-For when the direct peer is a local/reverse-proxy address;
        // public clients must not be able to spoof the header to bypass limits.
        if (isTrustedProxy(remote)) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                return forwarded.split(",")[0].trim();
            }
        }
        return remote;
    }

    private static boolean isTrustedProxy(String address) {
        return address.equals("::1") || address.equals("0:0:0:0:0:0:0:1")
                || address.startsWith("127.")
                || address.startsWith("10.")
                || address.startsWith("192.168.")
                || address.matches("172\\.(1[6-9]|2[0-9]|3[01])\\..*");
    }
}
