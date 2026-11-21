package net.methanium.veiled.tutorial;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class TutorialProgressTest {
    @TempDir Path path;

    @Test
    void preservesTheExactVersionAndDispositionAcrossRestarts() throws Exception {
        var player = UUID.randomUUID();
        var introduction = TutorialLessonRegistry.INTRODUCTION;
        var step = introduction.steps().getFirst();
        var paused = new TutorialProgress(player, introduction.id(), "legacy-preview",
            TutorialProgress.Disposition.PAUSED, Set.of(), step.id());
        var store = new TutorialProgressStore(path);
        store.save(paused);

        var recovered = new TutorialProgressStore(path).load().get(player);
        assertEquals(paused, recovered);
        assertTrue(recovered.disposition().blocksAdmission());
        assertNull(TutorialLessonRegistry.resolve(recovered.tutorialId(), recovered.contentVersion()));

        var skipped = new TutorialProgress(player, recovered.tutorialId(), recovered.contentVersion(),
            TutorialProgress.Disposition.SKIPPED, recovered.completedSteps(), recovered.checkpointId());
        store.save(skipped);
        assertEquals(skipped, new TutorialProgressStore(path).load().get(player));
        assertFalse(skipped.disposition().blocksAdmission());
    }

    @Test
    void resumesOnlyAnOrderedCheckpoint() {
        var lesson = TutorialLessonRegistry.INTRODUCTION;
        var step = lesson.steps().getFirst();
        var player = UUID.randomUUID();
        var valid = new TutorialProgress(player, lesson.id(), lesson.version(), TutorialProgress.Disposition.IN_PROGRESS,
            Set.of(), step.id());
        var invalid = new TutorialProgress(player, lesson.id(), lesson.version(), TutorialProgress.Disposition.IN_PROGRESS,
            Set.of(step.id()), step.id());

        assertEquals(step, TutorialLessonRegistry.resolve(valid.tutorialId(), valid.contentVersion()).resume(valid));
        assertNull(lesson.resume(invalid));
        assertTrue(step.requirement().accepts(new TutorialLessonRegistry.EnteredRegion("tutorial-arrival")));
        assertFalse(step.requirement().accepts(new TutorialLessonRegistry.EnteredRegion("other")));
    }
}
