package com.honeychain.config;

import com.honeychain.ratelimit.RateLimitDecision;
import com.honeychain.ratelimit.RateLimitProperties;
import com.honeychain.ratelimit.RateLimitService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Applies the configured rate-limit policy to API requests.
 *
 * <p>This filter runs after Spring Security so dashboard requests carry the authenticated JWT
 * subject. Subjects are either the resolved client IP, the JWT subject (user id), or a device id
 * checked inside {@code IngestService} after device authentication. The left-most
 * X-Forwarded-For entry is never trusted: forwarding headers are only read from configured proxy
 * peers, and the client is the right-most untrusted address in the chain.
 */
public class ApiRateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ApiRateLimitFilter.class);

    private static final List<Pattern> SENSITIVE_MUTATION_PATTERNS = List.of(
            Pattern.compile("^/api/harvest-sessions/[^/]+/(confirm|reject|cancel|final-weight)$"),
            Pattern.compile("^/api/hives/[^/]+/weight/recalibrate$"),
            Pattern.compile("^/api/hives/[^/]+/harvest-goal(?:/.*)?$"),
            Pattern.compile("^/api/devices(?:/.*)?$"),
            Pattern.compile("^/api/device-provisioning/(claim|verify-pin)$"),
            Pattern.compile("^/api/dev/simulator(?:/.*)?$"),
            Pattern.compile("^/api/batches/[^/]+/blockchain-records$"));

    private record Candidate(String rule, String subject, int limit) {}

    private record CidrBlock(byte[] network, int prefixBits) {
        boolean contains(byte[] address) {
            if (address == null || address.length != network.length) {
                return false;
            }
            int fullBytes = prefixBits / 8;
            int remainingBits = prefixBits % 8;
            for (int i = 0; i < fullBytes; i++) {
                if (address[i] != network[i]) {
                    return false;
                }
            }
            if (remainingBits == 0) {
                return true;
            }
            int mask = (0xFF << (8 - remainingBits)) & 0xFF;
            return (address[fullBytes] & mask) == (network[fullBytes] & mask);
        }
    }

    private final RateLimitService limiter;
    private final RateLimitProperties properties;
    private final List<CidrBlock> trustedProxies;

    public ApiRateLimitFilter(RateLimitService limiter, RateLimitProperties properties) {
        this.limiter = limiter;
        this.properties = properties;
        this.trustedProxies = parseTrustedProxies(properties.getTrustedProxies());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (!properties.isEnabled()) {
            filterChain.doFilter(request, response);
            return;
        }

        String clientAddress = clientAddress(request);
        List<RateLimitDecision> passed = new ArrayList<>();
        for (Candidate candidate : candidatesFor(request, clientAddress)) {
            RateLimitDecision decision = limiter.check(candidate.rule(), candidate.subject(), candidate.limit());
            if (!decision.allowed()) {
                writeRateLimitResponse(response, decision);
                return;
            }
            passed.add(decision);
        }

        if (!passed.isEmpty()) {
            applyHeaders(response, mostRestrictive(passed));
        }
        filterChain.doFilter(request, response);
    }

    private List<Candidate> candidatesFor(HttpServletRequest request, String clientAddress) {
        String uri = request.getRequestURI();
        if (uri == null || clientAddress == null) {
            return List.of();
        }
        String method = request.getMethod() == null ? "GET" : request.getMethod().toUpperCase(Locale.ROOT);
        List<Candidate> candidates = new ArrayList<>(2);

        boolean publicApi = uri.startsWith("/api/public/");
        boolean ingestApi = uri.startsWith("/api/ingest/");
        boolean provisioningApi = uri.startsWith("/api/device-provisioning/");

        if (publicApi) {
            candidates.add(new Candidate("public-ip", clientAddress, properties.getPublicPerIp()));
        } else if (ingestApi) {
            candidates.add(new Candidate("ingest-ip", clientAddress, properties.getIngestPerIp()));
        } else if (provisioningApi) {
            candidates.add(new Candidate("provisioning-ip", clientAddress, properties.getProvisioningPerIp()));
        }

        // Public verification and ingest have their own subject model (ingest per-device limits are
        // enforced after device authentication in IngestService).
        if (publicApi || ingestApi || !uri.startsWith("/api/")) {
            return candidates;
        }

        String user = authenticatedSubject();
        if (user != null) {
            if (isReadMethod(method)) {
                candidates.add(new Candidate("reads-user", user, properties.getReadsPerUser()));
            } else if (isSensitiveMutation(uri)) {
                candidates.add(new Candidate("sensitive-user", user,
                        properties.getSensitiveMutationsPerUser()));
            } else {
                candidates.add(new Candidate("mutations-user", user, properties.getMutationsPerUser()));
            }
        }
        return candidates;
    }

    private static boolean isReadMethod(String method) {
        return method.equals("GET") || method.equals("HEAD") || method.equals("OPTIONS");
    }

    private static boolean isSensitiveMutation(String uri) {
        for (Pattern pattern : SENSITIVE_MUTATION_PATTERNS) {
            if (pattern.matcher(uri).matches()) {
                return true;
            }
        }
        return false;
    }

    private static String authenticatedSubject() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return null;
        }
        String name = authentication.getName();
        return name == null || name.isBlank() ? null : name;
    }

    private static RateLimitDecision mostRestrictive(List<RateLimitDecision> decisions) {
        RateLimitDecision selected = decisions.get(0);
        for (RateLimitDecision decision : decisions) {
            if (decision.remaining() < selected.remaining()
                    || (decision.remaining() == selected.remaining()
                        && decision.limit() < selected.limit())) {
                selected = decision;
            }
        }
        return selected;
    }

    private static void writeRateLimitResponse(HttpServletResponse response, RateLimitDecision decision)
            throws IOException {
        response.setStatus(429);
        response.setHeader("Retry-After", Long.toString(decision.resetSeconds()));
        applyHeaders(response, decision);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"error\":\"Too many requests. Please retry later.\"}");
    }

    private static void applyHeaders(HttpServletResponse response, RateLimitDecision decision) {
        response.setHeader("RateLimit-Limit", Integer.toString(decision.limit()));
        response.setHeader("RateLimit-Remaining", Integer.toString(decision.remaining()));
        response.setHeader("RateLimit-Reset", Long.toString(decision.resetSeconds()));
    }

    /**
     * Resolves the client address without trusting arbitrary forwarding headers.
     *
     * <p>If the direct peer is not a configured trusted proxy, forwarding headers are ignored.
     * Otherwise X-Forwarded-For is walked from right to left (skipping trusted proxy hops), which
     * makes client-supplied left-most entries unable to bypass or poison the bucket. X-Real-IP is
     * accepted only as a fallback when a trusted proxy supplies it.
     */
    String clientAddress(HttpServletRequest request) {
        String remote = normalizeIp(request.getRemoteAddr());
        if (remote == null) {
            remote = "unknown";
        }
        if (!isTrustedProxy(remote)) {
            return remote;
        }

        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            List<String> chain = new ArrayList<>();
            for (String part : forwardedFor.split(",")) {
                String ip = normalizeIp(part.trim());
                if (ip != null) {
                    chain.add(ip);
                }
            }
            if (!chain.isEmpty()) {
                chain.add(remote);
                for (int i = chain.size() - 1; i >= 0; i--) {
                    String candidate = chain.get(i);
                    if (!isTrustedProxy(candidate)) {
                        return candidate;
                    }
                }
                // Every hop is a trusted proxy: the left-most entry is the original client.
                return chain.get(0);
            }
        }

        String realIp = normalizeIp(request.getHeader("X-Real-IP"));
        if (realIp != null) {
            return realIp;
        }
        return remote;
    }

    private boolean isTrustedProxy(String address) {
        byte[] parsed = parseIp(address);
        if (parsed == null) {
            return false;
        }
        for (CidrBlock block : trustedProxies) {
            if (block.contains(parsed)) {
                return true;
            }
        }
        return false;
    }

    private static List<CidrBlock> parseTrustedProxies(List<String> entries) {
        List<CidrBlock> blocks = new ArrayList<>();
        if (entries == null) {
            return blocks;
        }
        for (String entry : entries) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            String[] parts = entry.trim().split("/", -1);
            byte[] address = parseIp(parts[0]);
            if (address == null || parts.length > 2) {
                log.warn("Ignoring invalid trusted proxy entry: {}", entry);
                continue;
            }
            int maxBits = address.length * 8;
            int prefix = maxBits;
            if (parts.length == 2) {
                try {
                    prefix = Integer.parseInt(parts[1]);
                } catch (NumberFormatException e) {
                    log.warn("Ignoring invalid trusted proxy prefix: {}", entry);
                    continue;
                }
            }
            if (prefix < 0 || prefix > maxBits) {
                log.warn("Ignoring out-of-range trusted proxy prefix: {}", entry);
                continue;
            }
            byte[] network = Arrays.copyOf(address, address.length);
            int fullBytes = prefix / 8;
            int remainingBits = prefix % 8;
            if (remainingBits > 0) {
                network[fullBytes] &= (byte) ((0xFF << (8 - remainingBits)) & 0xFF);
            }
            for (int i = fullBytes + (remainingBits > 0 ? 1 : 0); i < network.length; i++) {
                network[i] = 0;
            }
            blocks.add(new CidrBlock(network, prefix));
        }
        return blocks;
    }

    /** Returns canonical bytes for an IP literal, or null for blanks/hostnames/zone ids. */
    private static byte[] parseIp(String value) {
        String candidate = normalizeIp(value);
        if (candidate == null) {
            return null;
        }
        try {
            return InetAddress.getByName(candidate).getAddress();
        } catch (Exception e) {
            return null;
        }
    }

    private static String normalizeIp(String value) {
        if (value == null) {
            return null;
        }
        String candidate = value.trim();
        if (candidate.isEmpty() || candidate.length() > 64
                || !(candidate.contains(".") || candidate.contains(":"))
                || !candidate.matches("[0-9a-fA-F:.]+")) {
            return null;
        }
        try {
            return InetAddress.getByName(candidate).getHostAddress();
        } catch (Exception e) {
            return null;
        }
    }
}
