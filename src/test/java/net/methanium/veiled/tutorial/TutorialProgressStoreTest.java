package net.methanium.veiled.tutorial;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class TutorialProgressStoreTest {
    @TempDir Path directory;

    @Test void pausedAdmissionPolicySurvivesRestartWithoutRuntimeIdentity() throws Exception {
        var player = UUID.randomUUID();
        var checkpoint = new TutorialProgress(player, "basics", "v1", TutorialDisposition.PAUSED, Set.of("reference"), "approach");
        new TutorialProgressStore(directory).save(checkpoint);
        var restored = new TutorialProgressStore(directory).load().get(player);
        assertEquals(checkpoint, restored);
        assertTrue(restored.disposition().blocksMatchAdmission());
        assertFalse(TutorialDisposition.SKIPPED.blocksMatchAdmission());
        assertFalse(TutorialDisposition.COMPLETED.blocksMatchAdmission());
        var json = Files.readString(directory.resolve(player + ".json"));
        assertFalse(json.contains("contextId"));
        assertFalse(json.contains("membershipEpoch"));
    }

    @Test void failedSkipWriteRetainsThePriorAdmissionBlock() throws Exception {
        var player = UUID.randomUUID();
        var store = new TutorialProgressStore(directory);
        var prior = new TutorialProgress(player, "basics", "v1", TutorialDisposition.IN_PROGRESS, Set.of(), "start");
        store.save(prior);
        Files.createDirectory(directory.resolve(player + ".json.tmp"));
        assertThrows(java.io.IOException.class, () -> store.save(new TutorialProgress(player, "basics", "v1", TutorialDisposition.SKIPPED, Set.of(), "start")));
        assertEquals(prior, new TutorialProgressStore(directory).load().get(player));
    }

    @Test void checkpointFilenameMustMatchItsPlayerIdentity() throws Exception {
        var player = UUID.randomUUID();
        var store = new TutorialProgressStore(directory);
        store.save(new TutorialProgress(player, "basics", "v1", TutorialDisposition.COMPLETED, Set.of("start"), "start"));
        Files.move(directory.resolve(player + ".json"), directory.resolve(UUID.randomUUID() + ".json"));
        assertThrows(java.io.IOException.class, store::load);
    }
}
