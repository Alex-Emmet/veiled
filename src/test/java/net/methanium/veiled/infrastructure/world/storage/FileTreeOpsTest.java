package net.methanium.veiled.infrastructure.world.storage;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.LinkOption;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileTreeOpsTest {
    @TempDir java.nio.file.Path temp;

    @Test
    void copiesAndDeletesNestedTrees() throws Exception {
        var source = temp.resolve("source");
        var target = temp.resolve("target");
        Files.createDirectories(source.resolve("nested"));
        Files.writeString(source.resolve("nested/file.dat"), "payload");

        FileTreeOps.copyTree(source, target, () -> false);
        assertTrue(Files.exists(target.resolve("nested/file.dat")));
        FileTreeOps.deleteTree(target);
        assertFalse(Files.exists(target));
    }

    @Test
    void reportsBytesBeforeFileCompletionAndCountsEmptyEntries() throws Exception {
        var source = Files.createDirectory(temp.resolve("progress-source"));
        Files.write(source.resolve("large"), new byte[160_000]);
        Files.createFile(source.resolve("empty"));
        var reports = new java.util.ArrayList<IoProgress>();
        var target = temp.resolve("progress-target");
        var cancellation = new IoCancellation(() -> false, value -> {
            reports.add(value);
            if (value.unit() == IoProgress.Unit.BYTES && value.completed() == 65_536) {
                org.junit.jupiter.api.Assertions.assertEquals(65_536, target.resolve("large").toFile().length());
            }
        });
        FileTreeOps.copyTree(source, target, cancellation);
        assertTrue(reports.stream().anyMatch(value -> value.unit() == IoProgress.Unit.BYTES && value.completed() == 65_536));
        assertTrue(reports.stream().anyMatch(value -> value.unit() == IoProgress.Unit.BYTES && value.completed() == 160_000));
        assertTrue(reports.stream().anyMatch(value -> value.unit() == IoProgress.Unit.ENTRIES && value.completed() == 3));
    }

    @Test
    void quarantineMovesTreeAwayAndPreservesData() throws Exception {
        var source = temp.resolve("runtime");
        Files.createDirectories(source);
        Files.writeString(source.resolve("level.dat"), "payload");

        var moved = temp.resolve("trash").resolve("runtime");
        FileTreeOps.quarantine(source, moved);
        assertFalse(Files.exists(source));
        assertTrue(Files.readString(moved.resolve("level.dat")).equals("payload"));
    }

    @Test
    void deletesDanglingRootLinkAndAcceptsConfirmedAbsence() throws Exception {
        var root = Files.createSymbolicLink(temp.resolve("link"), temp.resolve("missing-target"));
        FileTreeOps.deleteTree(root);
        assertTrue(Files.notExists(root, LinkOption.NOFOLLOW_LINKS));
        FileTreeOps.deleteTree(root);
    }
}
