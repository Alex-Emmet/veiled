package net.methanium.veiled.client.navigation;

import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphRequestPayload;

// Road and physical page reads share one allowance that stays inside the server's per-peer navigation admission.
final class ClientNavigationTransferBudget {
    static final int MAX_IN_FLIGHT = NavigationGraphRequestPayload.MAX_IN_FLIGHT;
    // Half the server's burst and refill leaves room for preload requests, tick skew and packets bunched in transit.
    static final int BURST = NavigationGraphRequestPayload.ADMISSION_BURST / 2;
    static final int REFILL = NavigationGraphRequestPayload.ADMISSION_REFILL / 2;
    // Prefetch leaves these slots and send tokens to requests a search is waiting on.
    static final int BLOCKING_RESERVE = 2;

    private int inFlight, tokens = BURST, sampled;
    private boolean started;

    // Claims an in-flight slot and a send token for a new request.
    synchronized boolean admit(int tick, boolean blocking) {
        refill(tick);
        int reserve = blocking ? 0 : BLOCKING_RESERVE;
        if (inFlight + reserve >= MAX_IN_FLIGHT || tokens <= reserve) return false;
        inFlight++;
        tokens--;
        return true;
    }

    // Claims a send token for a request that already holds a slot.
    synchronized boolean resend(int tick) {
        refill(tick);
        if (tokens == 0) return false;
        tokens--;
        return true;
    }

    synchronized void release() {
        if (inFlight == 0) throw new IllegalStateException("Navigation transfer slot released twice");
        inFlight--;
    }

    synchronized int inFlight() { return inFlight; }

    private void refill(int tick) {
        if (!started) {
            started = true;
            sampled = tick;
            return;
        }
        int elapsed = tick - sampled;
        if (elapsed <= 0) return;
        sampled = tick;
        tokens = Math.min(BURST, tokens + Math.min(elapsed, BURST) * REFILL);
    }
}
