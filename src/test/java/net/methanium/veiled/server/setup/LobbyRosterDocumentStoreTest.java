package net.methanium.veiled.server.setup;

import com.google.gson.Gson;
import net.methanium.veiled.connection.JoinState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LobbyRosterDocumentStoreTest {
    @TempDir Path temporary;

    @Test
    void migrationPreservesPreferencesAndKeepsNamesSeparate() throws IOException {
        var legacy = new WaitingRosterStore(temporary.resolve("roster.json"));
        var roster = new WaitingRoster();
        UUID yes = UUID.randomUUID(), no = UUID.randomUUID(), auto = UUID.randomUUID();
        roster.setState(yes, "Alice", JoinState.EXPLICIT_YES);
        roster.setState(no, "Bob", JoinState.EXPLICIT_NO);
        roster.remember(auto, "Carol");
        legacy.save(roster);

        var opened = LobbyRosterDocumentStore.open(legacy);
        try (var store = opened.store()) {
            assertEquals(List.of(yes, no), opened.committed().preferences().stream().map(WaitingRoster.Entry::playerId).toList());
            assertEquals(List.of(yes, no, auto), opened.identities().stream().map(KnownPlayerDirectory.Identity::playerId).toList());
            assertEquals(roster.entries(), legacy.load().entries());
            assertThrows(IOException.class, () -> LobbyRosterDocumentStore.open(legacy));
        }

        Files.writeString(temporary.resolve("roster.json"), "damaged legacy file");
        var restarted = LobbyRosterDocumentStore.open(legacy);
        try (var store = restarted.store()) {
            assertEquals(opened.committed(), restarted.committed());
        }
    }

    @Test
    void candidateValidationLeavesPriorRosterUntouched() {
        var roster = new WaitingRoster();
        UUID id = UUID.randomUUID();
        var prior = new WaitingRoster.Entry(id, "Alice", JoinState.EXPLICIT_YES);
        roster.replacePreferences(List.of(prior));
        assertThrows(IllegalArgumentException.class, () -> roster.replacePreferences(List.of(prior, prior)));
        assertThrows(IllegalArgumentException.class, () -> roster.replacePreferences(List.of(
            new WaitingRoster.Entry(UUID.randomUUID(), "\n", JoinState.EXPLICIT_NO))));
        assertEquals(List.of(prior), roster.entries());
    }

    @Test
    void restartRecognizesExactPriorAndCandidateAndRefusesUnrelatedContents() throws IOException {
        var legacy = new WaitingRosterStore(temporary.resolve("roster.json"));
        var opened = LobbyRosterDocumentStore.open(legacy);
        var prior = opened.committed();
        var candidate = next(prior, "Alice");
        var gson = new Gson();
        var file = temporary.resolve("roster-preferences.json");
        var recovery = temporary.resolve("roster-preferences.json.recovery");
        var intent = new LobbyRosterDocumentStore.Recovery(prior, candidate);
        try (var store = opened.store()) {
            Files.writeString(recovery, gson.toJson(intent));
            assertEquals(prior, store.recover());
            assertFalse(Files.exists(recovery));
        }

        Files.writeString(recovery, gson.toJson(intent));
        Files.writeString(file, gson.toJson(candidate));
        var restarted = LobbyRosterDocumentStore.open(legacy);
        try (var store = restarted.store()) {
            assertEquals(candidate, restarted.committed());
            assertFalse(Files.exists(recovery));
        }

        Files.writeString(recovery, gson.toJson(intent));
        Files.writeString(file, gson.toJson(new LobbyRosterDocument(candidate.commitId(), candidate.preferenceRevision(),
            candidate.operationId(), candidate.operationDigest(), List.of())));
        assertThrows(IOException.class, () -> LobbyRosterDocumentStore.open(legacy));
        assertEquals(gson.toJson(intent), Files.readString(recovery));
    }

    @Test
    void atomicWriteRetainsPreviousSnapshot() throws IOException {
        var opened = LobbyRosterDocumentStore.open(new WaitingRosterStore(temporary.resolve("roster.json")));
        try (var store = opened.store()) {
            var candidate = next(opened.committed(), "Alice");
            assertEquals(new LobbyRosterDocumentStore.WriteResult.Committed(candidate.commitId()), store.write(opened.committed(), candidate));
            assertEquals(candidate, store.recover());
            assertTrue(Files.isRegularFile(temporary.resolve("roster-preferences.json.previous")));
        }
    }

    private static LobbyRosterDocument next(LobbyRosterDocument prior, String name) {
        return new LobbyRosterDocument(UUID.randomUUID(), prior.preferenceRevision() + 1, UUID.randomUUID(), "1".repeat(64),
            List.of(new WaitingRoster.Entry(UUID.randomUUID(), name, JoinState.EXPLICIT_NO)));
    }
}
