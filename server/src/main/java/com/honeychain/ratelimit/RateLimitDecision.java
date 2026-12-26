package com.honeychain.ratelimit;

/** Result of checking one rate-limit bucket. */
public record RateLimitDecision(boolean allowed, int limit, int remaining, long resetSeconds) {

    public static RateLimitDecision allowed(int limit, int remaining, long resetSeconds) {
        return new RateLimitDecision(true, limit, Math.max(0, remaining), Math.max(1, resetSeconds));
    }

    public static RateLimitDecision rejected(int limit, long resetSeconds) {
        return new RateLimitDecision(false, limit, 0, Math.max(1, resetSeconds));
    }
}
