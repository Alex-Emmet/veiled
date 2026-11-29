package net.methanium.veiled.client.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Finalization;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Origin;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Outcome;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Purpose;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;

final class EditorSavePresentationTest {
    @Test void automaticDraftAndPublicationMessagesUseTheAuthoritativeStageAndRevision() {
        record Case(Purpose purpose, Origin origin, String kind) {}
        for (var example : List.of(new Case(Purpose.DRAFT, Origin.USER, "draft"),
                new Case(Purpose.DRAFT, Origin.AUTOMATIC_CHECKPOINT, "automatic"),
                new Case(Purpose.PUBLISH, Origin.USER, "publish"))) {
            UUID operation = UUID.randomUUID();
            var running = EditorSavePresentation.text(new EditorSaveProgress(operation, 1, example.purpose(), example.origin(),
                Phase.COPYING_WORLD, Outcome.RUNNING, Finalization.NOT_TERMINAL, null));
            assertEquals("screen.veiled.map_editor.progress." + example.kind(), key(running));
            assertEquals("screen.veiled.map_editor.phase.copying_world", key(running.getSiblings().getLast()));

            var completed = EditorSavePresentation.text(new EditorSaveProgress(operation, 2, example.purpose(), example.origin(),
                Phase.FINALIZING, Outcome.SUCCEEDED, Finalization.COMPLETE, 7L));
            assertEquals("screen.veiled.map_editor.progress." + example.kind() + "_saved", key(completed));
            var revision = (TranslatableContents) completed.getSiblings().getLast().getContents();
            assertEquals("screen.veiled.map_editor.progress.revision", revision.getKey());
            assertEquals(7L, revision.getArgs()[0]);
        }
    }

    @Test void recoveryAndCommittedProblemsCannotBePresentedAsSuccess() {
        record Case(Outcome outcome, Finalization finalization, String key, Long revision) {}
        for (var example : List.of(new Case(Outcome.FAILED, Finalization.COMPLETE, "failed", null),
                new Case(Outcome.FAILED, Finalization.RECOVERY_REQUIRED, "reconciliation_required", null),
                new Case(Outcome.RECONCILIATION_REQUIRED, Finalization.RECOVERY_REQUIRED, "reconciliation_required", null),
                new Case(Outcome.COMMITTED_WITH_PROBLEM, Finalization.RECOVERY_REQUIRED, "committed_with_problem", 7L))) {
            var text = EditorSavePresentation.text(new EditorSaveProgress(UUID.randomUUID(), 1, Purpose.PUBLISH, Origin.USER,
                Phase.RECONCILING, example.outcome(), example.finalization(), example.revision()));
            assertEquals("screen.veiled.map_editor.progress." + example.key(), key(text));
        }
    }

    private static String key(Component text) { return ((TranslatableContents) text.getContents()).getKey(); }
}
