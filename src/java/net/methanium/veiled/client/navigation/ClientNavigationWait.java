package net.methanium.veiled.client.navigation;

import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;

final class ClientNavigationWait {
    private long since;
    private PerformanceStage stage;

    void pause(PerformanceStage stage, long now) {
        this.stage = stage;
        since = now;
    }

    void resume(long now, PerformanceRegistry registry) {
        if (stage == null) return;
        registry.recordWall(stage, now - since);
        clear();
    }

    void clear() { stage = null; }
}
