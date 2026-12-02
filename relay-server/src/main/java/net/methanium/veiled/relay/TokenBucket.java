package net.methanium.veiled.relay;

import java.time.Duration;

final class TokenBucket {
    private final double capacity, refillPerNano;
    private double tokens;
    private long last;
    TokenBucket(long capacity, long refill, Duration period, long now) {
        if (capacity<=0 || refill<=0 || period.isZero() || period.isNegative()) throw new IllegalArgumentException();
        this.capacity=capacity; this.tokens=capacity; this.refillPerNano=(double)refill/period.toNanos(); this.last=now;
    }
    synchronized boolean take(long cost,long now) {
        if (cost<=0 || cost>capacity) return false;
        long elapsed=now-last;
        if (elapsed>0) { tokens=Math.min(capacity,tokens+elapsed*refillPerNano); last=now; }
        if (tokens<cost) return false;
        tokens-=cost; return true;
    }
}
