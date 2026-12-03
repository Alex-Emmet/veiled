package net.methanium.veiled.server.hosting;

import java.io.IOException;
import java.nio.file.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class RoomProfileRepositoryTest {
    @TempDir Path root;
    @Test void migrationKeepsIndependentLegacyRoomsAndTheirData() throws Exception {
        for(String name:new String[]{"map_a","map_b"}) {
            Files.createDirectory(root.resolve(name));Files.writeString(root.resolve(name).resolve("room.json"),"legacy snapshot");
            Files.writeString(root.resolve(name).resolve("approved.json"),name);
        }
        var repository=new RoomProfileRepository(root);
        var first=repository.list();assertEquals(2,first.size());
        assertEquals(first,new RoomProfileRepository(root).list());
        assertNotEquals(first.get(0).id(),first.get(1).id());
        for(var profile:first)assertEquals(profile.directory(),Files.readString(repository.path(profile).resolve("approved.json")));
    }
    @Test void profileLockAndPathValidationPreventConcurrentOrForeignOwnership() throws Exception {
        var repository=new RoomProfileRepository(root);var profile=repository.create(UUID.randomUUID(),"Room");
        try(var owner=repository.acquire(profile)) {
            assertThrows(IOException.class,() -> new RoomProfileRepository(root).acquire(profile));
            owner.requestRelease().get();
        }
        try(var next=repository.acquire(profile)){assertNotNull(next);}
        assertThrows(IllegalArgumentException.class,() -> new RoomProfileRepository.Profile(UUID.randomUUID(),"../foreign","Room"));
        var linked=new RoomProfileRepository.Profile(UUID.randomUUID(),"linked","Room");
        Files.createSymbolicLink(root.resolve("linked"),root.resolve(profile.directory()));
        assertThrows(IOException.class,() -> repository.path(linked));
    }
    @Test void renamePreservesIdentityAndDirectory() throws Exception {
        var repository = new RoomProfileRepository(root);
        var original = repository.create(UUID.randomUUID(), "Old name");
        var renamed = repository.rename(original.id(), "New name");
        assertEquals(original.id(), renamed.id());
        assertEquals(original.directory(), renamed.directory());
        assertEquals(renamed, repository.list().get(0));
        assertTrue(Files.isDirectory(repository.path(renamed)));
        assertThrows(IOException.class, () -> repository.rename(UUID.randomUUID(), "Missing"));
    }
}
