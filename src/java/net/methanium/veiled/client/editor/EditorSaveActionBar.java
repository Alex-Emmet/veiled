package net.methanium.veiled.client.editor;

import java.util.Objects;
import net.methanium.veiled.config.model.VeiledTicks;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress;

/** A notice consumes its lifetime only when selected by the shared action-bar owner. */
final class EditorSaveActionBar {
    static final long TERMINAL_VISIBLE_TICKS = VeiledTicks.seconds(5);

    private EditorSaveProgress progress;
    private long remainingVisibleTicks;
    private boolean attached;

    void accept(EditorSaveProgress accepted) {
        progress = Objects.requireNonNull(accepted);
        remainingVisibleTicks = TERMINAL_VISIBLE_TICKS;
        attached = true;
    }

    EditorSaveProgress nextVisible() {
        if (progress == null) return null;
        if (attached && (progress.outcome() == EditorSaveProgress.Outcome.RUNNING
                || progress.finalization() == EditorSaveProgress.Finalization.RECOVERY_REQUIRED)) return progress;
        if (remainingVisibleTicks == 0) return null;
        remainingVisibleTicks--;
        return progress;
    }

    void detach() {
        // Save-and-exit can close the attachment before the next HUD tick.
        if (progress == null || progress.outcome() == EditorSaveProgress.Outcome.RUNNING) clear();
        else attached = false;
    }

    void clear() {
        progress = null;
        remainingVisibleTicks = 0;
        attached = false;
    }
}
