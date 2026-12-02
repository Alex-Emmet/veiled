package net.methanium.veiled.map.persistence;

import static net.methanium.veiled.map.persistence.DeletionRecoveryReport.Blocker.ARTIFACT_PIN;
import static net.methanium.veiled.map.persistence.DeletionRecoveryReport.Blocker.UNREADABLE_JOURNAL;
import static net.methanium.veiled.map.persistence.DeletionRecoveryReport.Disposition.CANCELLED_BEFORE_METADATA_MOVE;
import static net.methanium.veiled.map.persistence.DeletionRecoveryReport.Disposition.COMPLETED;
import static net.methanium.veiled.map.persistence.MapDeletionTransaction.Stage.METADATA_REMOVED;
import static net.methanium.veiled.map.persistence.MapDeletionTransaction.Stage.PREPARED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.fixtures.MapFixtures;
import net.methanium.veiled.map.publication.MapValidationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MapDeletionRecoveryTest {
    @TempDir Path root;

    @Test
    void preparedRecordWithUnmovedMetadataCancelsOnlyTheRequestedDeletion() {
        var fixture = new Fixture(root);
        fixture.maps.save(MapFixtures.map("village", 1));
        var village = fixture.prepare("village");
        var other = fixture.prepare("other-map");
        fixture.maps.retainDeletion(other.mapId(), other.templateId(), other.quarantineId());

        var report = fixture.recovery.recover(village.mapId());
        fixture.maps.installDeletionRecovery(report);
        assertEquals(CANCELLED_BEFORE_METADATA_MOVE, report.entries().get(village.mapId()).disposition());
        assertFalse(report.entries().get(village.mapId()).metadataRemoved());
        assertTrue(fixture.maps.hasKnownId(other.mapId()));
        assertEquals(List.of(other), fixture.transactions.load().transactions());
        assertTrue(fixture.recovery.recover(village.mapId()).entries().isEmpty());
    }

    @Test
    void recoverAfterQuarantineMoveRetainsPinnedArtifactThenCompletes() throws Exception {
        var fixture = new Fixture(root);
        fixture.maps.save(MapFixtures.map("village", 1));
        var deletion = fixture.prepare("village");
        var region = Files.createDirectories(root.resolve("source/region"));
        Files.writeString(region.resolve("r.0.0.mca"), "region");
        fixture.templates.publish(deletion.templateId(), 1, region.getParent(), "minecraft:overworld");
        fixture.maps.delete(deletion.mapId(), deletion.quarantineId());

        try (var pin = fixture.pins.pin(deletion.templateId(), 1)) {
            var report = fixture.recovery.recover(deletion.mapId());
            fixture.maps.installDeletionRecovery(report);
            var entry = report.entries().get(deletion.mapId());
            assertEquals(ARTIFACT_PIN, entry.blocker());
            assertTrue(entry.metadataRemoved());
            assertTrue(fixture.maps.hasKnownId(deletion.mapId()));
            assertTrue(fixture.templates.exists(deletion.templateId(), 1));
            assertEquals(METADATA_REMOVED, fixture.transactions.load().transactions().getFirst().stage());
        }

        var recovered = fixture.recovery.recover(deletion.mapId());
        fixture.maps.installDeletionRecovery(recovered);
        assertEquals(COMPLETED, recovered.entries().get(deletion.mapId()).disposition());
        assertFalse(fixture.maps.hasKnownId(deletion.mapId()));
        assertFalse(fixture.templates.exists(deletion.templateId(), 1));
        assertFalse(fixture.maps.deletionQuarantineExists(deletion.mapId(), deletion.quarantineId()));
        assertTrue(fixture.recovery.recover(deletion.mapId()).entries().isEmpty());
    }

    @Test
    void unreadableTombstoneRemainsAndBlocksPhysicalArtifactRetirement() throws Exception {
        var fixture = new Fixture(root);
        fixture.transactions.save(new MapDeletionTransaction("old", "old", List.of(1L), METADATA_REMOVED, null));
        var malformed = root.resolve("deletions/village.json");
        Files.writeString(malformed, "{");

        var report = fixture.recovery.recover("old");
        fixture.maps.installDeletionRecovery(report);
        assertEquals(UNREADABLE_JOURNAL, report.entries().get("old").blocker());
        assertTrue(fixture.maps.hasKnownId("village"));
        assertTrue(Files.exists(malformed));
        assertEquals(1, fixture.transactions.load().transactions().size());
    }

    private static final class Fixture {
        final MapRepository maps;
        final WorldTemplateStore templates;
        final MapDeletionTransactionStore transactions;
        final SpatialArtifactPins pins = new SpatialArtifactPins();
        final MapDeletionRecovery recovery;

        Fixture(Path root) {
            maps = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService());
            templates = new WorldTemplateStore(root.resolve("templates"));
            transactions = new MapDeletionTransactionStore(root.resolve("deletions"));
            recovery = new MapDeletionRecovery(maps, templates, new AcousticArtifactStore(root.resolve("acoustics")),
                transactions, new MapSaveTransactionStore(root.resolve("saves")), pins);
        }

        MapDeletionTransaction prepare(String id) {
            var deletion = new MapDeletionTransaction(id, id, List.of(1L), PREPARED, UUID.randomUUID().toString());
            transactions.save(deletion);
            return deletion;
        }
    }
}
