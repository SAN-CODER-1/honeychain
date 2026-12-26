package com.honeychain.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

class RateLimitServiceTest {

    /** Minimal in-memory stand-in for the atomic Lua increment script. */
    static class FakeRedis extends StringRedisTemplate {
        final Map<String, Long> counts = new ConcurrentHashMap<>();
        final AtomicInteger executeCalls = new AtomicInteger();
        volatile boolean fail;
        volatile String lastTtl;

        @Override
        @SuppressWarnings("unchecked")
        public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
            executeCalls.incrementAndGet();
            if (fail) {
                throw new RedisConnectionFailureException("redis down");
            }
            lastTtl = args.length > 0 ? String.valueOf(args[0]) : null;
            long count = counts.merge(keys.get(0), 1L, Long::sum);
            return (T) Long.valueOf(count);
        }
    }

    private static RateLimitProperties properties() {
        RateLimitProperties properties = new RateLimitProperties();
        properties.setEnabled(true);
        properties.setWindowSeconds(60);
        properties.setRedisFailureCooldownMs(5000);
        return properties;
    }

    @Test
    void redisPathEnforcesLimitPerRuleAndSubjectWithoutStoringRawIdentifiers() {
        FakeRedis redis = new FakeRedis();
        AtomicLong clock = new AtomicLong(1_800_000_000_000L);
        RateLimitService limiter = new RateLimitService(redis, properties(), clock::get);

        assertThat(limiter.check("reads-user", "user-a", 2).remaining()).isEqualTo(1);
        assertThat(limiter.check("reads-user", "user-a", 2).remaining()).isZero();
        RateLimitDecision rejected = limiter.check("reads-user", "user-a", 2);
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.remaining()).isZero();
        assertThat(rejected.resetSeconds()).isBetween(1L, 60L);

        // Different user and different rule both have independent buckets.
        assertThat(limiter.check("reads-user", "user-b", 2).allowed()).isTrue();
        assertThat(limiter.check("mutations-user", "user-a", 2).allowed()).isTrue();
        assertThat(redis.counts).hasSize(3);
        assertThat(redis.counts.keySet()).allSatisfy(key -> {
            assertThat(key).startsWith("hc:rl:v1:");
            assertThat(key).doesNotContain("user-a", "user-b", "reads-user");
        });
        assertThat(redis.lastTtl).isEqualTo("61000");
    }

    @Test
    void redisFailureFallsBackToLocalLimitsAndRecoversAfterCooldown() {
        FakeRedis redis = new FakeRedis();
        redis.fail = true;
        AtomicLong clock = new AtomicLong(1_800_000_000_000L);
        RateLimitProperties properties = properties();
        properties.setRedisFailureCooldownMs(5000);
        RateLimitService limiter = new RateLimitService(redis, properties, clock::get);

        assertThat(limiter.check("reads-user", "user-a", 2).allowed()).isTrue();
        assertThat(limiter.check("reads-user", "user-a", 2).allowed()).isTrue();
        assertThat(limiter.check("reads-user", "user-a", 2).allowed()).isFalse();
        // Still isolated while running on the local fallback.
        assertThat(limiter.check("reads-user", "user-b", 2).allowed()).isTrue();
        int callsDuringFailure = redis.executeCalls.get();

        // Within cooldown Redis is skipped entirely (no repeated 800ms connection waits).
        clock.addAndGet(1_000L);
        assertThat(limiter.check("reads-user", "user-c", 2).allowed()).isTrue();
        assertThat(redis.executeCalls.get()).isEqualTo(callsDuringFailure);

        // After cooldown Redis is retried and becomes authoritative again with a fresh bucket.
        redis.fail = false;
        properties.setWindowSeconds(60);
        clock.addAndGet(5_000L);
        RateLimitDecision recovered = limiter.check("reads-user", "user-a", 2);
        assertThat(recovered.allowed()).isTrue();
        assertThat(recovered.remaining()).isEqualTo(1);
        assertThat(redis.executeCalls.get()).isGreaterThan(callsDuringFailure);
    }

    @Test
    void fixedWindowStartsFreshBucketAfterWindowPasses() {
        FakeRedis redis = new FakeRedis();
        long base = 1_800_000_000_000L;
        AtomicLong clock = new AtomicLong(base);
        RateLimitProperties properties = properties();
        properties.setWindowSeconds(10);
        RateLimitService limiter = new RateLimitService(redis, properties, clock::get);

        assertThat(limiter.check("public-ip", "203.0.113.1", 1).allowed()).isTrue();
        assertThat(limiter.check("public-ip", "203.0.113.1", 1).allowed()).isFalse();

        clock.addAndGet(10_000L);
        assertThat(limiter.check("public-ip", "203.0.113.1", 1).allowed()).isTrue();
        assertThat(redis.counts).hasSize(2);
    }

    @Test
    void misconfiguredNonPositiveLimitFailsClosed() {
        FakeRedis redis = new FakeRedis();
        RateLimitService limiter = new RateLimitService(redis, properties());

        RateLimitDecision decision = limiter.check("public-ip", "203.0.113.1", 0);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.limit()).isZero();
        assertThat(redis.executeCalls.get()).isZero();
    }

    @Test
    void disabledLimiterAllowsAllRequestsWithoutTouchingRedis() {
        FakeRedis redis = new FakeRedis();
        RateLimitProperties properties = properties();
        properties.setEnabled(false);
        RateLimitService limiter = new RateLimitService(redis, properties);

        for (int i = 0; i < 10; i++) {
            assertThat(limiter.check("public-ip", "203.0.113.1", 1).allowed()).isTrue();
        }
        assertThat(redis.executeCalls.get()).isZero();
    }
}
