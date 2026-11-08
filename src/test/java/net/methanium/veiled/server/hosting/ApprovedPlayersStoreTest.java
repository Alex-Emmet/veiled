package net.methanium.veiled.server.hosting;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ApprovedPlayersStoreTest {
    @TempDir Path root;
    @Test void storesOnlyExplicitAccountUuidsAndRejectsMalformedLists() throws Exception {
        assertEquals(Set.of(),ApprovedPlayersStore.load(root));
        UUID first=UUID.randomUUID(),second=UUID.randomUUID();
        ApprovedPlayersStore.save(root,Set.of(first,second));
        assertEquals(Set.of(first,second),ApprovedPlayersStore.load(root));
        for (String invalid : List.of("{\"approvedPlayers\":[\"owner-name\"]}","{\"approvedPlayers\":[\""+first+"\",\""+first+"\"]}","{\"approvedPlayers\":null}","{\"approvedPlayers\":[],\"approvedPlayers\":[]}")) {
            Files.writeString(root.resolve("approved-players.json"),invalid);
            assertThrows(IOException.class,() -> ApprovedPlayersStore.load(root));
        }
    }
}
