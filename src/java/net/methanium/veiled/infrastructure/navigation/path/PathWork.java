package net.methanium.veiled.infrastructure.navigation.path;

import java.util.concurrent.CancellationException;

final class PathWork {
    private int remaining;

    PathWork(int budget) {
        if (budget <= 0) throw new IllegalArgumentException("Non-positive path work budget");
        remaining = budget;
    }

    boolean available() { return remaining > 0; }
    int remaining() { return remaining; }

    void spend(int work) {
        if (work < 0 || work > remaining) throw new IllegalArgumentException("Invalid path work amount");
        remaining -= work;
    }

    boolean take() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("Path search cancelled");
        if (remaining == 0) return false;
        spend(1);
        return true;
    }
}
