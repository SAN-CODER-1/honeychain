package com.honeychain.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class CacheServiceTest {

    record Sample(String name) {}

    @Test
    void disabledCacheAlwaysCallsLoader() {
        CacheService cache = CacheService.disabled();
        AtomicInteger calls = new AtomicInteger();
        String result = cache.getOrLoad("u1", "sample", Duration.ofSeconds(5),
                new TypeReference<String>() {}, () -> {
                    calls.incrementAndGet();
                    return "db";
                });
        assertThat(result).isEqualTo("db");
        assertThat(calls.get()).isEqualTo(1);
        cache.bump("u1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void cachesMissAndReturnsHitWithinGeneration() throws Exception {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get("hc:v1:gen:user-1")).thenReturn("0");
        when(ops.get("hc:v1:user-1:0:sample")).thenReturn(null, "{\"name\":\"cached\"}");

        CacheService cache = new CacheService(redis, new ObjectMapper(), true);
        AtomicInteger calls = new AtomicInteger();
        Sample first = cache.getOrLoad("user-1", "sample", Duration.ofSeconds(30),
                new TypeReference<Sample>() {}, () -> {
                    calls.incrementAndGet();
                    return new Sample("db");
                });
        Sample second = cache.getOrLoad("user-1", "sample", Duration.ofSeconds(30),
                new TypeReference<Sample>() {}, () -> {
                    calls.incrementAndGet();
                    return new Sample("db-again");
                });

        assertThat(first).isEqualTo(new Sample("db"));
        assertThat(second).isEqualTo(new Sample("cached"));
        assertThat(calls.get()).isEqualTo(1);
        verify(ops).set(eq("hc:v1:user-1:0:sample"), eq("{\"name\":\"db\"}"), eq(Duration.ofSeconds(30)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void bumpIncrementsScopeGeneration() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);

        CacheService cache = new CacheService(redis, new ObjectMapper(), true);
        cache.bump("user-1");

        verify(ops).increment("hc:v1:gen:user-1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void differentScopesUseSeparateKeysAndGenerations() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenReturn(null);

        CacheService cache = new CacheService(redis, new ObjectMapper(), true);
        cache.getOrLoad("user-a", "hives:list", Duration.ofSeconds(15),
                new TypeReference<String>() {}, () -> "a");
        cache.getOrLoad("user-b", "hives:list", Duration.ofSeconds(15),
                new TypeReference<String>() {}, () -> "b");

        verify(ops).get("hc:v1:gen:user-a");
        verify(ops).get("hc:v1:gen:user-b");
        verify(ops).set("hc:v1:user-a:0:hives:list", "\"a\"", Duration.ofSeconds(15));
        verify(ops).set("hc:v1:user-b:0:hives:list", "\"b\"", Duration.ofSeconds(15));

        // Invalidating one user's generation leaves other users' entries untouched.
        cache.bump("user-a");
        verify(ops).increment("hc:v1:gen:user-a");
        verify(ops, never()).increment("hc:v1:gen:user-b");
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisFailureFallsBackToLoader() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenThrow(new RuntimeException("redis down"));

        CacheService cache = new CacheService(redis, new ObjectMapper(), true);
        String result = cache.getOrLoad("user-1", "sample", Duration.ofSeconds(5),
                new TypeReference<String>() {}, () -> "db");
        cache.bump("user-1");

        assertThat(result).isEqualTo("db");
        verify(ops, never()).set(anyString(), anyString(), eq(Duration.ofSeconds(5)));
    }
}
