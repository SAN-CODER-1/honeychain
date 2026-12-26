package com.honeychain.config;

import com.honeychain.ratelimit.RateLimitProperties;
import com.honeychain.ratelimit.RateLimitService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the rate-limit servlet filter in the full application context. Keeping this out of
 * component scanning means controller slice tests that only import SecurityConfig are unaffected.
 */
@Configuration
public class RateLimitConfig {

    @Bean
    ApiRateLimitFilter apiRateLimitFilter(RateLimitService limiter, RateLimitProperties properties) {
        return new ApiRateLimitFilter(limiter, properties);
    }
}
