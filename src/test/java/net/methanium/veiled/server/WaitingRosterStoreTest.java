package net.methanium.veiled.server;

import net.methanium.veiled.connection.JoinState;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.setup.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WaitingRosterStoreTest {
    @TempDir Path temp;

    @Test
    void savesPreferencesAndUndecidedIdentities() {
        Path file = temp.resolve("roster.json");
        WaitingRosterStore store = new WaitingRosterStore(file);
        WaitingRoster roster = new WaitingRoster();
        UUID optedOut = UUID.randomUUID();
        UUID optedIn = UUID.randomUUID();
        UUID automatic = UUID.randomUUID();
        roster.setState(optedOut, "Alice", JoinState.EXPLICIT_NO);
        roster.setState(optedIn, "Bob", JoinState.EXPLICIT_YES);
        roster.remember(automatic, "Cara");
        store.save(roster);

        WaitingRoster loaded = store.load();
        assertEquals(JoinState.EXPLICIT_NO, loaded.state(optedOut));
        assertEquals(JoinState.EXPLICIT_YES, loaded.state(optedIn));
        assertEquals(JoinState.UNDECIDED, loaded.state(automatic));
        assertEquals("Alice", loaded.find(optedOut).orElseThrow().lastKnownName());
        assertEquals("Cara", loaded.find(automatic).orElseThrow().lastKnownName());
    }
}
