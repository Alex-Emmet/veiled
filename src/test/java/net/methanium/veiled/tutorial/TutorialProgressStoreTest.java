package net.methanium.veiled.tutorial;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class TutorialProgressStoreTest {
    @TempDir Path directory;

    @Test
    void readsOneParticipantAndSeparatesFailureKinds() throws Exception {
        var store = new TutorialProgressStore(directory);
        var valid = UUID.randomUUID();
        var broken = UUID.randomUUID();
        var mismatch = UUID.randomUUID();
        var unavailable = UUID.randomUUID();
        var completed = checkpoint(valid, TutorialProgress.Disposition.COMPLETED);
        store.save(completed);
        Files.writeString(file(broken), "{# malformed}");
        Files.copy(file(valid), file(mismatch));
        Files.createDirectory(file(unavailable));

        assertEquals(new TutorialLoadResult.Loaded(completed), store.load(valid));
        assertInstanceOf(TutorialLoadResult.Missing.class, store.load(UUID.randomUUID()));
        assertInvalid(store.load(broken), TutorialLoadResult.InvalidReason.MALFORMED);
        Files.write(file(broken), new byte[] {(byte) 0xC0, (byte) 0xAF});
        assertInvalid(store.load(broken), TutorialLoadResult.InvalidReason.MALFORMED);
        Files.writeString(file(broken), """
            {"playerId":"%s","tutorialId":"","contentVersion":"2","disposition":"COMPLETED","completedSteps":[],"checkpointId":"find-arrival"}
            """.formatted(broken));
        assertInvalid(store.load(broken), TutorialLoadResult.InvalidReason.MALFORMED);
        assertInvalid(store.load(mismatch), TutorialLoadResult.InvalidReason.IDENTITY_MISMATCH);
        assertInstanceOf(TutorialLoadResult.Unavailable.class, store.load(unavailable));
    }

    @Test
    void validatesOnlyActiveSupportedPrefixes() throws Exception {
        var store = new TutorialProgressStore(directory);
        var player = UUID.randomUUID();
        store.save(checkpoint(player, TutorialProgress.Disposition.IN_PROGRESS));
        assertInvalid(store.load(player), TutorialLoadResult.InvalidReason.INVALID_CHECKPOINT);

        var completed = checkpoint(player, TutorialProgress.Disposition.COMPLETED);
        store.save(completed);
        assertEquals(new TutorialLoadResult.Loaded(completed), store.load(player));
    }

    @Test
    void limitsBytesEvenWhenTheOpenedStreamKeepsGrowing() throws Exception {
        var store = new TutorialProgressStore(directory);
        var limit = TutorialProgressStore.MAX_CHECKPOINT_BYTES;
        var growing = new InputStream() {
            private int read;

            @Override public int read() {
                if (read > limit) fail("The checkpoint reader exceeded its byte limit");
                read++;
                return 'x';
            }

            @Override public int available() { return 0; }
        };
        assertInvalid(store.read(UUID.randomUUID(), growing), TutorialLoadResult.InvalidReason.TOO_LARGE);
        var player = UUID.randomUUID();
        Files.write(file(player), new byte[limit + 1]);
        assertInvalid(store.load(player), TutorialLoadResult.InvalidReason.TOO_LARGE);
    }

    @Test
    void anEstablishedDirectoryDisappearingIsAStorageFailure() throws Exception {
        var store = new TutorialProgressStore(directory);
        var player = UUID.randomUUID();

        assertInstanceOf(TutorialLoadResult.Missing.class, store.load(player));
        Files.delete(directory);
        assertInstanceOf(TutorialLoadResult.Unavailable.class, store.load(player));
        assertThrows(java.io.IOException.class, () -> store.save(checkpoint(player, TutorialProgress.Disposition.SKIPPED)));
        assertFalse(Files.exists(directory));
    }

    @Test
    void failureBeforeRenameCleansTheOwnedTemporary() throws Exception {
        failureAtPreservationMoveCleansOnlyTheOwnedTemporary(false);
    }

    @Test
    void failureAfterRenamePreservesTheCompletedCopy() throws Exception {
        failureAtPreservationMoveCleansOnlyTheOwnedTemporary(true);
    }

    private void failureAtPreservationMoveCleansOnlyTheOwnedTemporary(boolean renamed) throws Exception {
        var player = invalidCheckpoint("{ broken");
        var original = file(player);
        var store = new TutorialProgressStore(directory, (temporary, target) -> {
            assertEquals("{ broken", Files.readString(temporary));
            if (renamed) DurableFiles.replace(temporary, target);
            throw new IOException(renamed ? "after rename" : "before rename");
        });

        var failure = failedPreservation(store, player);
        assertEquals(renamed ? "after rename" : "before rename", failure.getMessage());
        if (renamed) assertPreservation(original, "{ broken", "{ broken");
        else {
            assertEquals("{ broken", Files.readString(original));
            try (var entries = Files.list(directory)) {
                assertEquals(java.util.List.of(original), entries.toList());
            }
        }
    }

    @Test
    void aChangedSourceLeavesTheCopiedBytesInTheCompletedBackup() throws Exception {
        var player = invalidCheckpoint("{ old");
        var original = file(player);
        var store = new TutorialProgressStore(directory, (temporary, target) -> {
            Files.writeString(original, "{ new");
            DurableFiles.replace(temporary, target);
        });

        var failure = failedPreservation(store, player);
        assertEquals("Tutorial checkpoint changed after preservation", failure.getMessage());
        assertPreservation(original, "{ new", "{ old");
    }

    private UUID invalidCheckpoint(String content) throws IOException {
        var player = UUID.randomUUID();
        Files.writeString(file(player), content);
        return player;
    }

    private static IOException failedPreservation(TutorialProgressStore store, UUID player) {
        var invalid = assertInstanceOf(TutorialLoadResult.Invalid.class, store.load(player));
        return assertThrows(IOException.class, () -> store.preserveInvalid(player, invalid));
    }

    private void assertPreservation(Path original, String originalContent, String preservedContent) throws IOException {
        assertEquals(originalContent, Files.readString(original));
        try (var entries = Files.list(directory)) {
            var backup = entries.filter(path -> !path.equals(original)).toList();
            assertEquals(1, backup.size());
            assertTrue(backup.getFirst().getFileName().toString().endsWith(".json"));
            assertEquals(preservedContent, Files.readString(backup.getFirst()));
        }
    }

    static TutorialProgress checkpoint(UUID player, TutorialProgress.Disposition disposition) {
        var lesson = TutorialLessonRegistry.INTRODUCTION;
        var step = lesson.steps().getFirst();
        return new TutorialProgress(player, lesson.id(), lesson.version(), disposition, Set.of(step.id()), step.id());
    }

    private Path file(UUID player) { return directory.resolve(player + ".json"); }

    private static void assertInvalid(TutorialLoadResult result, TutorialLoadResult.InvalidReason expected) {
        assertEquals(expected, assertInstanceOf(TutorialLoadResult.Invalid.class, result).reason());
    }
}
