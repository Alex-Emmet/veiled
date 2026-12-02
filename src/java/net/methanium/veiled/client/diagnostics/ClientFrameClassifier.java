package net.methanium.veiled.client.diagnostics;

import net.methanium.veiled.debug.client.FrameWindowAccumulator.Coverage;

/** Pure classification. Transition intervals never train a stable-workload baseline. */
final class ClientFrameClassifier {
    private ClientFrameClassifier() {}

    static Coverage scene(boolean minimized, boolean focused, boolean loading, boolean paused, boolean screen) {
        if (minimized) return Coverage.MINIMIZED;
        if (!focused) return Coverage.UNFOCUSED;
        if (loading) return Coverage.LOADING;
        if (paused) return Coverage.PAUSED;
        return screen ? Coverage.ACTIVE_UI : Coverage.ACTIVE_WORLD;
    }

    static Coverage interval(Coverage previous, Coverage current, boolean sameScene) {
        return sameScene && previous == current ? previous : Coverage.TRANSITION;
    }

    static long targetPeriodNanos(int capFramesPerSecond, boolean vsync) {
        // A configured cap alone cannot resolve VSync's effective presentation rate.
        if (vsync || capFramesPerSecond <= 0) return 0;
        return 1_000_000_000L / capFramesPerSecond + (1_000_000_000L % capFramesPerSecond == 0 ? 0 : 1);
    }
}
