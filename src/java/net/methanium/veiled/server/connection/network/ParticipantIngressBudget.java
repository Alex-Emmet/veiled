package net.methanium.veiled.server.connection.network;

final class ParticipantIngressBudget {
    private final int capacity;
    private final int refill;
    private int remaining;
    private long sampledTick;

    ParticipantIngressBudget(int capacity, int refill, long tick) {
        if (capacity < 1 || refill < 1) throw new IllegalArgumentException("Invalid ingress budget");
        this.capacity = capacity;
        this.refill = refill;
        this.remaining = capacity;
        this.sampledTick = tick;
    }

    boolean spend(long tick) {
        if (tick > sampledTick) {
            long elapsed = Math.min(tick - sampledTick, capacity);
            remaining = (int) Math.min(capacity, remaining + elapsed * refill);
            sampledTick = tick;
        }
        if (remaining == 0) return false;
        remaining--;
        return true;
    }

    int retryAfterTicks(long tick) {
        long delay = sampledTick - tick + Math.ceilDiv(1, refill);
        return Math.toIntExact(Math.max(1, delay));
    }
}
