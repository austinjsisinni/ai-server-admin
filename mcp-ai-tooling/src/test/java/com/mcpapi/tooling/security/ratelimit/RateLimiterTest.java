package com.mcpapi.tooling.security.ratelimit;

import com.mcpapi.tooling.security.auth.AgentIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link RateLimiter}.
 * Pure Java — no Bukkit/MockBukkit needed.
 */
class RateLimiterTest {

    private RateLimiter rateLimiter;

    @BeforeEach
    void setUp() {
        rateLimiter = new RateLimiter();
    }

    /** Agent that allows 5 requests/second (burst = 10). */
    private AgentIdentity agent(String id, int ratePerSecond) {
        return new AgentIdentity(id, List.of("*"), ratePerSecond);
    }

    @Test
    @DisplayName("Agent with rate limit 5 can burst 10 requests immediately")
    void burstAllowance() {
        AgentIdentity a = agent("burst-agent", 5);
        int successCount = 0;
        for (int i = 0; i < 10; i++) {
            if (rateLimiter.tryAcquire(a)) successCount++;
        }
        assertThat(successCount).isEqualTo(10); // 2x burst = 10
    }

    @Test
    @DisplayName("Requests beyond burst are denied")
    void beyondBurstDenied() {
        AgentIdentity a = agent("limited-agent", 5);
        // drain burst
        for (int i = 0; i < 10; i++) rateLimiter.tryAcquire(a);
        // 11th should be denied
        assertThat(rateLimiter.tryAcquire(a)).isFalse();
    }

    @Test
    @DisplayName("Different agents have independent buckets")
    void independentBuckets() {
        AgentIdentity a1 = agent("agent-1", 2);
        AgentIdentity a2 = agent("agent-2", 2);
        // drain agent-1 (burst = 4)
        for (int i = 0; i < 4; i++) rateLimiter.tryAcquire(a1);
        // agent-1 exhausted, agent-2 still has tokens
        assertThat(rateLimiter.tryAcquire(a1)).isFalse();
        assertThat(rateLimiter.tryAcquire(a2)).isTrue();
    }

    @Test
    @DisplayName("Removing bucket resets the rate limit")
    void removeBucketResetsLimit() {
        AgentIdentity a = agent("reset-agent", 1);
        // drain burst (= 2 tokens)
        rateLimiter.tryAcquire(a);
        rateLimiter.tryAcquire(a);
        assertThat(rateLimiter.tryAcquire(a)).isFalse();

        // remove and re-acquire — bucket is recreated fresh
        rateLimiter.removeBucket("reset-agent");
        assertThat(rateLimiter.tryAcquire(a)).isTrue();
    }

    @Test
    @DisplayName("getRemaining returns -1 for unknown agent")
    void remainingUnknownAgent() {
        assertThat(rateLimiter.getRemaining("unknown")).isEqualTo(-1L);
    }

    @Test
    @DisplayName("getRemaining decreases after each tryAcquire")
    void remainingDecreases() {
        AgentIdentity a = agent("remaining-agent", 10);
        // first tryAcquire creates the bucket
        rateLimiter.tryAcquire(a);
        long remaining = rateLimiter.getRemaining("remaining-agent");
        assertThat(remaining).isLessThan(20); // less than full burst of 20
    }
}
