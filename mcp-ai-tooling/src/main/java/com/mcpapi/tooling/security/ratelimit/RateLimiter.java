package com.mcpapi.tooling.security.ratelimit;

import com.mcpapi.tooling.security.auth.AgentIdentity;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-agent token-bucket rate limiter.
 * Allows burst up to 2x the configured rate limit.
 */
public class RateLimiter {

    private final Map<String, TokenBucket> buckets = new ConcurrentHashMap<>();

    public RateLimiter() {}

    /**
     * Check if the agent is allowed to make a request.
     *
     * @return true if allowed, false if rate-limited
     */
    public boolean tryAcquire(AgentIdentity agent) {
        TokenBucket bucket = buckets.computeIfAbsent(
                agent.getAgentId(),
                id -> new TokenBucket(agent.getRateLimit())
        );
        return bucket.tryConsume();
    }

    /**
     * Remove a bucket (on agent disconnect / token revoke).
     */
    public void removeBucket(String agentId) {
        buckets.remove(agentId);
    }

    /**
     * Get remaining tokens for diagnostics.
     */
    public long getRemaining(String agentId) {
        TokenBucket bucket = buckets.get(agentId);
        return bucket != null ? bucket.getTokens() : -1L;
    }

    // ─── Token Bucket ─────────────────────────────────────────

    private static final class TokenBucket {
        private final int capacity;
        private final int refillRate;    // tokens per second
        private final AtomicLong tokens;
        private volatile long lastRefillNanos;

        TokenBucket(int ratePerSecond) {
            this.capacity = ratePerSecond * 2; // 2x burst
            this.refillRate = ratePerSecond;
            this.tokens = new AtomicLong(capacity);
            this.lastRefillNanos = System.nanoTime();
        }

        synchronized boolean tryConsume() {
            refill();
            long current = tokens.get();
            if (current <= 0) return false;
            tokens.decrementAndGet();
            return true;
        }

        long getTokens() {
            refill();
            return tokens.get();
        }

        private void refill() {
            long now = System.nanoTime();
            long elapsed = now - lastRefillNanos;
            if (elapsed <= 0) return;

            long tokensToAdd = (elapsed * refillRate) / 1_000_000_000L;
            if (tokensToAdd <= 0) return;

            tokens.updateAndGet(t -> Math.min(capacity, t + tokensToAdd));
            lastRefillNanos = now;
        }
    }
}
