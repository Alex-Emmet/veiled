package net.methanium.veiled.client.navigation;

import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;

final class ClientNavigationWait {
    private long since;
    private PerformanceStage stage;

    PerformanceStage stage() { return stage; }

    void pause(PerformanceStage stage, long now) {
        this.stage = stage;
        since = now;
    }

    long resume(long now, PerformanceRegistry registry) {
        if (stage == null) return 0;
        long elapsed = now - since;
        registry.recordWall(stage, elapsed);
        clear();
        return elapsed;
    }

    void clear() { stage = null; }
}
