package com.honeychain.ratelimit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

/**
 * Distributed fixed-window rate limiter backed by Redis.
 *
 * <p>The Redis path uses an atomic Lua increment+expire script so limits are shared across all
 * backend replicas. If Redis is unreachable (or during the short failure cooldown) an in-memory
 * per-instance limiter takes over so the API stays protected instead of failing open.
 */
@Service
public class RateLimitService {

    private static final Logger log = LoggerFactory.getLogger(RateLimitService.class);
    private static final String PREFIX = "hc:rl:v1:";
    private static final int MAX_LOCAL_ENTRIES = 10_000;
    private static final long WARN_INTERVAL_MS = 60_000L;

    private static final DefaultRedisScript<Long> INCREMENT_SCRIPT = new DefaultRedisScript<>("""
            local current = redis.call('INCR', KEYS[1])
            if current == 1 or redis.call('PTTL', KEYS[1]) < 0 then
                redis.call('PEXPIRE', KEYS[1], ARGV[1])
            end
            return current
            """, Long.class);

    private record LocalWindow(long expiresAtMs, int count) {}

    private final StringRedisTemplate redis;
    private final RateLimitProperties properties;
    private final LongSupplier nowMs;
    private final ConcurrentHashMap<String, LocalWindow> localWindows = new ConcurrentHashMap<>();
    private final AtomicLong redisRetryAtMs = new AtomicLong(0);
    private final AtomicLong lastWarnAtMs = new AtomicLong(0);

    @Autowired
    public RateLimitService(StringRedisTemplate redis, RateLimitProperties properties) {
        this(redis, properties, System::currentTimeMillis);
    }

    RateLimitService(StringRedisTemplate redis, RateLimitProperties properties, LongSupplier nowMs) {
        this.redis = redis;
        this.properties = properties;
        this.nowMs = nowMs;
    }

    /**
     * Counts one request for {@code rule + subject} and decides whether it is within {@code limit}
     * for the current window. Subjects must never be raw secrets/tokens.
     */
    public RateLimitDecision check(String rule, String subject, int limit) {
        if (!properties.isEnabled()) {
            return RateLimitDecision.allowed(Math.max(0, limit), Math.max(0, limit), 0);
        }
        int windowSeconds = Math.max(1, properties.getWindowSeconds());
        if (limit <= 0) {
            // Fail closed on a misconfigured zero/negative limit instead of silently disabling it.
            return RateLimitDecision.rejected(0, windowSeconds);
        }
        long windowMs = Duration.ofSeconds(windowSeconds).toMillis();
        long now = nowMs.getAsLong();
        long windowStart = Math.floorDiv(now, windowMs) * windowMs;
        long windowEnd = windowStart + windowMs;
        long resetSeconds = Math.max(1L, (windowEnd - now + 999L) / 1000L);
        String key = key(rule, subject, windowStart);

        long count = increment(key, windowMs + 1_000L, now);
        if (count > limit) {
            return RateLimitDecision.rejected(limit, resetSeconds);
        }
        return RateLimitDecision.allowed(limit, (int) (limit - count), resetSeconds);
    }

    /** Exposed for tests and clean shutdown of the fallback map. */
    void clearLocalFallback() {
        localWindows.clear();
    }

    private long increment(String key, long ttlMs, long now) {
        if (redis != null && now >= redisRetryAtMs.get()) {
            try {
                Long value = redis.execute(INCREMENT_SCRIPT, List.of(key), Long.toString(ttlMs));
                if (value != null) {
                    return value;
                }
            } catch (Exception e) {
                redisRetryAtMs.set(now + Math.max(0L, properties.getRedisFailureCooldownMs()));
                warn("Redis rate limit failed; using local fallback limiter", e);
            }
        }
        return localIncrement(key, now + ttlMs, now);
    }

    private long localIncrement(String key, long expiresAtMs, long now) {
        LocalWindow window = localWindows.compute(key, (ignored, current) -> {
            if (current == null || now >= current.expiresAtMs()) {
                return new LocalWindow(expiresAtMs, 1);
            }
            return new LocalWindow(current.expiresAtMs(), current.count() + 1);
        });
        if (localWindows.size() > MAX_LOCAL_ENTRIES) {
            localWindows.entrySet().removeIf(entry -> now >= entry.getValue().expiresAtMs());
        }
        return window.count();
    }

    static String key(String rule, String subject, long windowStart) {
        String raw = rule + "|" + subject + "|" + windowStart;
        return PREFIX + sha256Hex(raw);
    }

    private static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void warn(String message, Exception e) {
        long now = System.currentTimeMillis();
        long last = lastWarnAtMs.get();
        if (now - last >= WARN_INTERVAL_MS && lastWarnAtMs.compareAndSet(last, now)) {
            log.warn("{}: {}", message, e.getMessage());
        }
    }
}
