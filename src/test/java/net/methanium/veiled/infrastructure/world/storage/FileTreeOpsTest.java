package net.methanium.veiled.infrastructure.world.storage;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;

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
    void quarantineMovesTreeAwayAndPreservesData() throws Exception {
        var source = temp.resolve("runtime");
        Files.createDirectories(source);
        Files.writeString(source.resolve("level.dat"), "payload");

        var moved = temp.resolve("trash").resolve("runtime");
        FileTreeOps.quarantine(source, moved);
        assertFalse(Files.exists(source));
        assertTrue(Files.readString(moved.resolve("level.dat")).equals("payload"));
    }
}
