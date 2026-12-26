package com.honeychain.ratelimit;

/** Raised by services that know the authenticated subject only after parsing/authenticating it. */
public class RateLimitExceededException extends RuntimeException {

    private final RateLimitDecision decision;

    public RateLimitExceededException(RateLimitDecision decision) {
        super("Too many requests. Please retry later.");
        this.decision = decision;
    }

    public RateLimitDecision decision() {
        return decision;
    }
}
