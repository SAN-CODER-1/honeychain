package com.honeychain.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Only needed when pg_cron is unavailable. Enable with honeychain.aggregation-fallback-enabled=true */
@Component
@ConditionalOnProperty(name = "honeychain.aggregation-fallback-enabled", havingValue = "true")
public class AggregationFallback {

    private final JdbcClient jdbc;

    public AggregationFallback(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(cron = "0 * * * * *")
    public void run() {
        jdbc.sql("SELECT public.aggregate_sensor_windows()").query().listOfRows();
    }
}
