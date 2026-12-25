package com.honeychain.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Redis-backed read-through cache.
 *
 * <p>Every cached entry is namespaced by a scope (usually the authenticated user's UUID) and a
 * monotonically increasing generation counter. Mutations bump the scope generation, which
 * invalidates all of that scope's entries without scanning Redis keys. If Redis is unavailable
 * all operations fall back to the loader so the API keeps working from PostgreSQL.
 */
@Service
public class CacheService {

    private static final Logger log = LoggerFactory.getLogger(CacheService.class);
    private static final String PREFIX = "hc:v1:";
    private static final long WARN_INTERVAL_MS = 60_000L;

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final boolean enabled;
    private final AtomicLong lastWarnAt = new AtomicLong(0);

    public CacheService(StringRedisTemplate redis,
                        ObjectMapper mapper,
                        @Value("${honeychain.cache.enabled:true}") boolean enabled) {
        this.redis = redis;
        this.mapper = mapper;
        this.enabled = enabled;
    }

    /** Cache instance used by tests or explicit wiring; never touches Redis. */
    public static CacheService disabled() {
        return new CacheService(null, null, false);
    }

    public boolean isEnabled() {
        return enabled && redis != null && mapper != null;
    }

    public <T> T getOrLoad(String scope, String name, Duration ttl,
                           TypeReference<T> type, Supplier<T> loader) {
        if (!isEnabled()) {
            return loader.get();
        }
        String generation = readGeneration(scope);
        if (generation == null) {
            // Redis error: bypass cache and read from the database.
            return loader.get();
        }
        String key = entryKey(scope, generation, name);
        try {
            String cached = redis.opsForValue().get(key);
            if (cached != null) {
                return mapper.readValue(cached, type);
            }
        } catch (Exception e) {
            warn("Cache read failed for " + name, e);
        }

        T value = loader.get();
        if (value != null) {
            try {
                redis.opsForValue().set(key, mapper.writeValueAsString(value), ttl);
            } catch (Exception e) {
                warn("Cache write failed for " + name, e);
            }
        }
        return value;
    }

    /** Invalidates every cached entry belonging to the scope. */
    public void bump(String scope) {
        if (!isEnabled()) {
            return;
        }
        try {
            redis.opsForValue().increment(generationKey(scope));
        } catch (Exception e) {
            warn("Cache invalidation failed for scope " + scope, e);
        }
    }

    private String readGeneration(String scope) {
        try {
            String value = redis.opsForValue().get(generationKey(scope));
            return value == null ? "0" : value;
        } catch (Exception e) {
            warn("Cache generation read failed for scope " + scope, e);
            return null;
        }
    }

    private static String generationKey(String scope) {
        return PREFIX + "gen:" + scope;
    }

    private static String entryKey(String scope, String generation, String name) {
        return PREFIX + scope + ":" + generation + ":" + name;
    }

    private void warn(String message, Exception e) {
        long now = System.currentTimeMillis();
        long last = lastWarnAt.get();
        if (now - last >= WARN_INTERVAL_MS && lastWarnAt.compareAndSet(last, now)) {
            log.warn("{} (is Redis running? falling back to database): {}", message, e.getMessage());
        }
    }
}
