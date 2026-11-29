package net.methanium.veiled.client.editor;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.UUID;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Finalization;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Origin;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Outcome;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Purpose;
import org.junit.jupiter.api.Test;

final class EditorSaveActionBarTest {
    @Test void runningAndRecoveryNoticesRemainUntilAnAuthoritativeUpdate() {
        var notice = new EditorSaveActionBar();
        for (var progress : java.util.List.of(
                progress(Outcome.RUNNING, Finalization.NOT_TERMINAL),
                progress(Outcome.FAILED, Finalization.RECOVERY_REQUIRED),
                progress(Outcome.COMMITTED_WITH_PROBLEM, Finalization.RECOVERY_REQUIRED),
                progress(Outcome.RECONCILIATION_REQUIRED, Finalization.RECOVERY_REQUIRED))) {
            notice.accept(progress);
            for (long tick = 0; tick <= EditorSaveActionBar.TERMINAL_VISIBLE_TICKS; tick++)
                assertSame(progress, notice.nextVisible());
        }
        var recovered = progress(Outcome.SUCCEEDED, Finalization.COMPLETE);
        notice.accept(recovered);
        for (long tick = 0; tick < EditorSaveActionBar.TERMINAL_VISIBLE_TICKS; tick++)
            assertSame(recovered, notice.nextVisible());
        assertNull(notice.nextVisible());
    }

    @Test void ordinarySuccessAndFailureExpireAfterTheirVisibleLifetime() {
        var notice = new EditorSaveActionBar();
        for (var outcome : java.util.List.of(Outcome.SUCCEEDED, Outcome.FAILED)) {
            var progress = progress(outcome, Finalization.COMPLETE);
            notice.accept(progress);
            for (long tick = 0; tick < EditorSaveActionBar.TERMINAL_VISIBLE_TICKS; tick++)
                assertSame(progress, notice.nextVisible());
            assertNull(notice.nextVisible());
            assertNull(notice.nextVisible());
        }
    }

    @Test void detachDropsRunningWorkButKeepsOnlyTheRemainingTerminalNotice() {
        var notice = new EditorSaveActionBar();
        notice.accept(progress(Outcome.RUNNING, Finalization.NOT_TERMINAL));
        notice.detach();
        assertNull(notice.nextVisible());

        var saved = progress(Outcome.SUCCEEDED, Finalization.COMPLETE);
        notice.accept(saved);
        assertSame(saved, notice.nextVisible());
        notice.detach();
        for (long tick = 1; tick < EditorSaveActionBar.TERMINAL_VISIBLE_TICKS; tick++)
            assertSame(saved, notice.nextVisible());
        assertNull(notice.nextVisible());
        notice.detach();
        assertNull(notice.nextVisible());

        var recovery = progress(Outcome.RECONCILIATION_REQUIRED, Finalization.RECOVERY_REQUIRED);
        notice.accept(recovery);
        notice.detach();
        for (long tick = 0; tick < EditorSaveActionBar.TERMINAL_VISIBLE_TICKS; tick++)
            assertSame(recovery, notice.nextVisible());
        assertNull(notice.nextVisible());
    }

    private static EditorSaveProgress progress(Outcome outcome, Finalization finalization) {
        return new EditorSaveProgress(UUID.randomUUID(), 1, Purpose.PUBLISH, Origin.USER, Phase.FINALIZING,
            outcome, finalization, outcome == Outcome.SUCCEEDED || outcome == Outcome.COMMITTED_WITH_PROBLEM ? 7L : null);
    }
}
