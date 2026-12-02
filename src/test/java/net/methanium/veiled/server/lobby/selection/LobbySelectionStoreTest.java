package net.methanium.veiled.server.lobby.selection;

import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore;
import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;
import net.methanium.veiled.server.lobby.PublicLobbyConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class LobbySelectionStoreTest {
    @TempDir Path root;
    private final LobbyReleaseIdentity identity = new LobbyReleaseIdentity("next", "lobby", 4, 3, "a".repeat(64));

    @Test void aFailedDirectoryBarrierNeedsReconciliationAfterReplacement() throws Exception {
        var files = new AtomicDocumentStore.FileOperations() {
            private boolean blocked = true;
            @Override public void forceDirectory(Path path) throws IOException {
                if (blocked) throw new IOException("Injected directory barrier failure");
                AtomicDocumentStore.FileOperations.super.forceDirectory(path);
            }
        };
        var store = new LobbySelectionStore(root.resolve("world.properties"), files);
        var operation = UUID.randomUUID();
        var attempt = store.prepare(operation, select(new PublicLobbyConfig(false, ""), identity), new PublicLobbyConfig(false, ""));
        var failure = assertInstanceOf(DurableWriteResult.Unresolved.class, store.write(attempt));
        assertEquals(operation, failure.attempt().operationId());
        assertEquals(operation, store.read().orElseThrow().value().commitId());

        files.blocked = false;
        assertInstanceOf(DurableWriteResult.Committed.class, store.reconcile(attempt));
        var reopened = new LobbySelectionStore(root.resolve("world.properties")).readConfig();
        assertEquals(identity, reopened.pinnedIdentity().orElseThrow());
        assertEquals(1, reopened.selectionDocument().orElseThrow().value().revision());
    }

    @Test void unsupportedAtomicReplacementRetainsThePreviousSelection() throws Exception {
        var original = new LobbySelectionStore(root.resolve("world.properties"));
        var installed = new LobbyReleaseIdentity("old", "lobby", 3, 2, "b".repeat(64));
        var first = original.prepare(UUID.randomUUID(), select(new PublicLobbyConfig(false, ""), installed), new PublicLobbyConfig(false, ""));
        assertInstanceOf(DurableWriteResult.Committed.class, original.write(first));
        var retained = original.readConfig();

        var files = new AtomicDocumentStore.FileOperations() {
            @Override public void atomicReplace(Path source, Path target) throws IOException {
                throw new AtomicMoveNotSupportedException(source.toString(), target.toString(), "Injected");
            }
        };
        var rejectedStore = new LobbySelectionStore(root.resolve("world.properties"), files);
        var replacement = rejectedStore.prepare(UUID.randomUUID(), select(retained, identity), retained);
        assertInstanceOf(DurableWriteResult.NotCommitted.class, rejectedStore.write(replacement));
        assertEquals(retained.selectionDocument().orElseThrow().sha256(), original.read().orElseThrow().sha256());
    }

    @Test void aMissingOrForeignMainDocumentIsNeverReplacedFromThePreviousSnapshot() throws Exception {
        var store = new LobbySelectionStore(root.resolve("world.properties"));
        var first = store.prepare(UUID.randomUUID(), select(new PublicLobbyConfig(false, ""), identity), new PublicLobbyConfig(false, ""));
        assertInstanceOf(DurableWriteResult.Committed.class, store.write(first));

        var prior = store.readConfig();
        var attempt = store.prepare(UUID.randomUUID(), select(prior, identity), prior);
        Path main = root.resolve("lobby-selection.json");
        Files.delete(main);
        assertInstanceOf(DurableWriteResult.Unresolved.class, store.write(attempt));
        assertFalse(Files.exists(main));

        byte[] foreign = "{\"schema\": 2}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(main, foreign);
        assertInstanceOf(DurableWriteResult.Unresolved.class, store.write(attempt));
        assertArrayEquals(foreign, Files.readAllBytes(main));
        assertThrows(IOException.class, store::readConfig);
    }

    @Test void restartChangesRetainAndClearTargetsAndUpdateDisabledStability() throws IOException {
        var store = new LobbySelectionStore(root.resolve("world.properties"));
        var absent = new PublicLobbyConfig(false, "");
        var first = store.prepare(UUID.randomUUID(), select(absent, identity), absent);
        assertInstanceOf(DurableWriteResult.Committed.class, store.write(first));

        var enabled = store.readConfig();
        var disabled = LobbySelectionState.from(enabled).apply(new LobbySelectionChange.Disable(), java.util.Optional.empty());
        var disable = store.prepare(UUID.randomUUID(), disabled, enabled);
        assertInstanceOf(DurableWriteResult.Committed.class, store.write(disable));
        assertFalse(store.readConfig().enabled());
        assertEquals(identity, store.readConfig().pinnedIdentity().orElseThrow());

        var files = new AtomicDocumentStore.FileOperations() {
            private boolean blocked = true;
            private int barriers;
            @Override public void forceDirectory(Path path) throws IOException {
                if (blocked && ++barriers > 1) throw new IOException("Injected clear-target directory barrier failure");
                AtomicDocumentStore.FileOperations.super.forceDirectory(path);
            }
        };
        var uncertainStore = new LobbySelectionStore(root.resolve("world.properties"), files);
        var prior = uncertainStore.readConfig();
        var desired = LobbySelectionState.from(prior).apply(new LobbySelectionChange.ClearTarget(), java.util.Optional.empty());
        UUID id = UUID.randomUUID();
        var clear = uncertainStore.prepare(id, desired, prior);
        assertInstanceOf(DurableWriteResult.Unresolved.class, uncertainStore.write(clear));
        assertTrue(uncertainStore.read().orElseThrow().value().target().isEmpty());
        files.blocked = false;
        assertInstanceOf(DurableWriteResult.Committed.class, uncertainStore.reconcile(clear));

        var cleared = store.readConfig();
        var stability = LobbySelectionState.from(cleared).apply(new LobbySelectionChange.UpdateStability(500), java.util.Optional.empty());
        assertInstanceOf(DurableWriteResult.Committed.class, store.write(store.prepare(UUID.randomUUID(), stability, cleared)));
        assertFalse(store.readConfig().enabled());
        assertTrue(store.readConfig().release().isEmpty());
        assertEquals(500, store.readConfig().stabilityMillis());
    }

    @Test void enrolledSavesRejectDisablingButAllowStabilityChanges() {
        assertThrows(net.methanium.veiled.server.runtime.VeiledOperationException.class,
            () -> LobbySelectionCoordinator.requireEnrollmentAllows(new LobbySelectionChange.Disable(), true));
        assertThrows(net.methanium.veiled.server.runtime.VeiledOperationException.class,
            () -> LobbySelectionCoordinator.requireEnrollmentAllows(new LobbySelectionChange.ClearTarget(), true));
        LobbySelectionCoordinator.requireEnrollmentAllows(new LobbySelectionChange.UpdateStability(500), true);
        LobbySelectionCoordinator.requireEnrollmentAllows(new LobbySelectionChange.Disable(), false);
    }

    private static LobbySelectionState select(PublicLobbyConfig prior, LobbyReleaseIdentity identity) {
        return LobbySelectionState.from(prior).apply(new LobbySelectionChange.Select(identity.releaseId()), java.util.Optional.of(identity));
    }

    @Test void legacyImportPreservesTheRequestedIdAndExactSourceBytes() throws Exception {
        var properties = root.resolve("world.properties");
        byte[] source = "# Original selection\npublicLobby.enabled=true\npublicLobby.release=missing\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(properties, source);
        var pins = new net.methanium.veiled.infrastructure.world.SpatialArtifactPins();
        var releases = new net.methanium.veiled.server.lobby.LobbyReleaseStore(root.resolve("releases"), root, null, null, pins);
        var store = new LobbySelectionStore(properties);
        var imported = store.loadOrImport(releases);
        assertTrue(imported.enabled());
        assertEquals("missing", imported.release());
        assertTrue(imported.pinnedIdentity().isEmpty());
        Path backup = root.resolve("lobby-selection-import").resolve(PackageHashes.sha256(source) + ".properties");
        assertArrayEquals(source, Files.readAllBytes(backup));
        assertArrayEquals(source, Files.readAllBytes(properties));
    }
}
