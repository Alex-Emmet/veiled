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
    void atomicWriteRetainsPreviousSnapshot() throws IOException {
        var opened = LobbyRosterDocumentStore.open(new WaitingRosterStore(temporary.resolve("roster.json")));
        try (var store = opened.store()) {
            var candidate = next(opened.committed(), "Alice");
            String legacy = "\n" + new Gson().toJson(opened.committed()) + "\n";
            Files.writeString(temporary.resolve("roster-preferences.json"), legacy);
            assertEquals(new LobbyRosterDocumentStore.WriteResult.Committed(candidate.commitId()), store.write(opened.committed(), candidate));
            assertEquals(candidate, store.recover());
            assertEquals(legacy, Files.readString(temporary.resolve("roster-preferences.json.previous")));
            assertEquals(candidate.operationDigest(), store.recover().operationDigest());

            UUID player = candidate.preferences().getFirst().playerId();
            opened.names().write(List.of(new KnownPlayerDirectory.Identity(player, "Renamed", 10)));
            opened.names().write(List.of(new KnownPlayerDirectory.Identity(player, "Older", 9)));
            assertEquals("Renamed", opened.names().load().getFirst().name());
            assertEquals(candidate, store.recover());
        }
    }

    @Test
    void restartRecognizesLegacyRecovery() throws IOException {
        assertRecoveryRecognizesExactDocuments(false);
    }

    @Test
    void restartRecognizesMixedWireRecoveryAndRefusesFutureVersions() throws IOException {
        assertRecoveryRecognizesExactDocuments(true);
    }

    private void assertRecoveryRecognizesExactDocuments(boolean versioned) throws IOException {
        var legacy = new WaitingRosterStore(temporary.resolve("roster.json"));
        var opened = LobbyRosterDocumentStore.open(legacy);
        var prior = opened.committed();
        var candidate = next(prior, "Alice");
        var gson = new Gson();
        var priorWire = gson.toJsonTree(prior).getAsJsonObject();
        var candidateWire = versioned ? LobbyRosterDocumentCodec.encode(candidate) : gson.toJsonTree(candidate).getAsJsonObject();
        var recovery = temporary.resolve("roster-preferences.json.recovery");
        var main = temporary.resolve("roster-preferences.json");
        var payload = new com.google.gson.JsonObject();
        payload.add("prior", priorWire);
        payload.add("candidate", candidateWire);
        var intent = versioned
            ? net.methanium.veiled.infrastructure.persistence.VersionedJsonEnvelope.wrap("veiled-lobby-roster-recovery", payload)
            : payload;
        try (var store = opened.store()) {
            Files.writeString(main, priorWire.toString());
            Files.writeString(recovery, intent.toString());
            assertEquals(prior, store.recover());
            assertFalse(Files.exists(recovery));
        }

        Files.writeString(main, candidateWire.toString());
        Files.writeString(recovery, intent.toString());
        var restarted = LobbyRosterDocumentStore.open(legacy);
        try (var store = restarted.store()) {
            assertEquals(candidate, restarted.committed());
            assertFalse(Files.exists(recovery));
        }

        var foreign = new LobbyRosterDocument(candidate.commitId(), candidate.preferenceRevision(),
            candidate.operationId(), candidate.operationDigest(), List.of());
        var foreignWire = versioned ? LobbyRosterDocumentCodec.encode(foreign) : gson.toJsonTree(foreign).getAsJsonObject();
        Files.writeString(main, foreignWire.toString());
        assertUnreadableDocumentRetained(legacy, recovery, intent.toString());
        if (!versioned) return;

        intent.addProperty("formatVersion", 2);
        assertUnreadableDocumentRetained(legacy, recovery, intent.toString());
        Files.delete(recovery);
        candidateWire.addProperty("formatVersion", 2);
        assertUnreadableDocumentRetained(legacy, main, candidateWire.toString());
    }

    private static void assertUnreadableDocumentRetained(WaitingRosterStore legacy, Path file, String content) throws IOException {
        Files.writeString(file, content);
        assertThrows(IOException.class, () -> LobbyRosterDocumentStore.open(legacy));
        assertEquals(content, Files.readString(file));
    }

    private static LobbyRosterDocument next(LobbyRosterDocument prior, String name) {
        return new LobbyRosterDocument(UUID.randomUUID(), prior.preferenceRevision() + 1, UUID.randomUUID(), "1".repeat(64),
            List.of(new WaitingRoster.Entry(UUID.randomUUID(), name, JoinState.EXPLICIT_NO)));
    }
}
