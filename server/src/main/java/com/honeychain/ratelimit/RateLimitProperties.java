package com.honeychain.ratelimit;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configurable rate-limit policy. Limits are requests per fixed one-minute window unless
 * {@link #windowSeconds} is overridden.
 */
@Component
@ConfigurationProperties(prefix = "honeychain.rate-limit")
public class RateLimitProperties {

    private boolean enabled = true;

    /**
     * Direct peers that are allowed to supply X-Forwarded-For / X-Real-IP. Entries may be single
     * IPs or CIDR blocks. Keep this list as narrow as possible in production.
     */
    private List<String> trustedProxies = new ArrayList<>(List.of(
            "127.0.0.1/32",
            "::1/128",
            "10.0.0.0/8",
            "172.16.0.0/12",
            "192.168.0.0/16"));

    private int windowSeconds = 60;

    private int publicPerIp = 120;
    private int provisioningPerIp = 60;

    // 100 devices posting every 3 seconds is ~2,000 req/min behind one farm NAT; keep headroom.
    private int ingestPerIp = 6000;
    private int ingestPerDevice = 60;

    private int readsPerUser = 600;
    private int mutationsPerUser = 120;
    private int sensitiveMutationsPerUser = 30;

    /** How long to skip Redis after a connection failure and use the local fallback limiter. */
    private long redisFailureCooldownMs = 5000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<String> getTrustedProxies() {
        return trustedProxies;
    }

    public void setTrustedProxies(List<String> trustedProxies) {
        this.trustedProxies = trustedProxies == null ? new ArrayList<>() : new ArrayList<>(trustedProxies);
    }

    public int getWindowSeconds() {
        return windowSeconds;
    }

    public void setWindowSeconds(int windowSeconds) {
        this.windowSeconds = windowSeconds;
    }

    public int getPublicPerIp() {
        return publicPerIp;
    }

    public void setPublicPerIp(int publicPerIp) {
        this.publicPerIp = publicPerIp;
    }

    public int getProvisioningPerIp() {
        return provisioningPerIp;
    }

    public void setProvisioningPerIp(int provisioningPerIp) {
        this.provisioningPerIp = provisioningPerIp;
    }

    public int getIngestPerIp() {
        return ingestPerIp;
    }

    public void setIngestPerIp(int ingestPerIp) {
        this.ingestPerIp = ingestPerIp;
    }

    public int getIngestPerDevice() {
        return ingestPerDevice;
    }

    public void setIngestPerDevice(int ingestPerDevice) {
        this.ingestPerDevice = ingestPerDevice;
    }

    public int getReadsPerUser() {
        return readsPerUser;
    }

    public void setReadsPerUser(int readsPerUser) {
        this.readsPerUser = readsPerUser;
    }

    public int getMutationsPerUser() {
        return mutationsPerUser;
    }

    public void setMutationsPerUser(int mutationsPerUser) {
        this.mutationsPerUser = mutationsPerUser;
    }

    public int getSensitiveMutationsPerUser() {
        return sensitiveMutationsPerUser;
    }

    public void setSensitiveMutationsPerUser(int sensitiveMutationsPerUser) {
        this.sensitiveMutationsPerUser = sensitiveMutationsPerUser;
    }

    public long getRedisFailureCooldownMs() {
        return redisFailureCooldownMs;
    }

    public void setRedisFailureCooldownMs(long redisFailureCooldownMs) {
        this.redisFailureCooldownMs = redisFailureCooldownMs;
    }
}
