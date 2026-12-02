package net.methanium.veiled.map;

import net.methanium.veiled.map.fixtures.MapFixtures;
import net.methanium.veiled.map.cartography.CartographyFixtures;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapJson;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapSaveRecovery;
import net.methanium.veiled.map.persistence.MapSaveTransaction;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.persistence.RecoveryReport;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.publication.PublicationRequirements;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;

class MapSaveRecoveryTest {
    @TempDir Path root;

    @Test
    void scopedRecoveryKeepsOtherParsedTransactionsBlocked() throws Exception {
        var fixture = new Fixture(root);
        fixture.prepare(1);
        var recovery = new MapSaveRecovery(fixture.maps, fixture.templates, fixture.acoustics, fixture.transactions);
        recovery.recover("other-map");
        assertTrue(recovery.blocksMap("village"));
        assertFalse(fixture.transactions.loadAll().isEmpty());
        recovery.recover("village");
        assertFalse(recovery.blocksMap("village"));
    }

    @Test
    void repairedMapParseProblemClearsOnSameInstance() throws Exception {
        var fixture = new Fixture(root);
        fixture.prepare(1);
        Path journal = root.resolve("transactions/village.json");
        String original = Files.readString(journal);
        Files.writeString(journal, "{");
        var recovery = new MapSaveRecovery(fixture.maps, fixture.templates, fixture.acoustics, fixture.transactions);
        recovery.recover();
        assertTrue(recovery.blocksMap("village"));
        assertFalse(recovery.blocksMap("other-map"));
        Files.writeString(journal, original);
        recovery.recover();
        assertFalse(recovery.blocksMap("village"));
    }

    @Test
    void repairedGlobalJournalProblemClearsOnSameInstance() throws Exception {
        var fixture = new Fixture(root);
        fixture.prepare(1);
        Path journal = root.resolve("transactions/village.json");
        Path invalid = journal.resolveSibling("invalid!.json");
        Files.move(journal, invalid);
        var recovery = new MapSaveRecovery(fixture.maps, fixture.templates, fixture.acoustics, fixture.transactions);
        recovery.recover();
        assertTrue(recovery.blocksMap("other-map"));
        assertTrue(recovery.problemForMap("other-map").contains("Unreadable save transaction"));
        Files.move(invalid, journal);
        recovery.recover();
        assertFalse(recovery.blocksMap("other-map"));
        assertFalse(recovery.blocksMap("village"));
        assertTrue(fixture.transactions.loadAll().isEmpty());
    }

    @Test
    void nonDirectoryJournalBlocksUntilRepaired() throws Exception {
        var fixture = new Fixture(root);
        Path journalRoot = root.resolve("transactions");
        Files.createDirectories(root);
        Files.writeString(journalRoot, "not a directory");
        var recovery = new MapSaveRecovery(fixture.maps, fixture.templates, fixture.acoustics, fixture.transactions);
        recovery.recover();
        assertTrue(recovery.blocksMap("village"));
        Files.delete(journalRoot);
        recovery.recover();
        assertFalse(recovery.blocksMap("village"));
    }

    @Test
    void missingUnresolvedTransactionDoesNotClearBlocker() throws Exception {
        var fixture = new Fixture(root);
        fixture.prepare(1);
        fixture.maps.save(MapFixtures.map("village", 1));
        var recovery = new MapSaveRecovery(fixture.maps, fixture.templates, fixture.acoustics, fixture.transactions);
        recovery.recover();
        assertTrue(recovery.blocksMap("village"));
        Files.delete(root.resolve("transactions/village.json"));
        recovery.recover("other-map");
        assertTrue(recovery.blocksMap("village"));
    }

    @Test void metadataRecoveryNeverDeletesSharedArtifacts() throws Exception {
        for (boolean committed : new boolean[] {false, true}) {
            var fixture = new Fixture(root.resolve(Boolean.toString(committed)));
            var previous = MapFixtures.map("village", 1);
            fixture.maps.save(previous); fixture.publish(1);
            fixture.acoustics.save("village", 1, net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid.topology(
                new net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid(0, 0, 0, 0, 0, 0)));
            var draft = MapDraft.from(previous); draft.setDisplayName("Updated settings");
            var next = draft.build(2).withArtifactRevision(1);
            fixture.transactions.write(new MapSaveTransaction(next.id(), next.worldTemplateId(), 2, next,
                MapSaveTransaction.SaveKind.PUBLISHED, MapSaveTransaction.Stage.PREPARED));
            if (committed) fixture.maps.save(next);
            fixture.recover();
            assertTrue(fixture.templates.exists("village", 1));
            assertTrue(fixture.acoustics.exists("village", 1));
            assertFalse(fixture.templates.exists("village", 2));
            org.junit.jupiter.api.Assertions.assertEquals(committed ? next : previous, fixture.maps.require("village"));
            assertTrue(fixture.transactions.loadAll().isEmpty());
        }
    }
    @Test void requiredMatchVariantIsIndependentOfNavigation() throws Exception {
        var fixture = new Fixture(root);
        var map = MapFixtures.map("village", 1);
        fixture.transactions.write(new MapSaveTransaction(map.id(), map.worldTemplateId(), 1, map,
            MapSaveTransaction.SaveKind.PUBLISHED, MapSaveTransaction.Stage.ACOUSTICS_PUBLISHED, false,
            new PublicationRequirements(true, false, true)));
        fixture.publish(1); fixture.maps.save(map);
        fixture.acoustics.save("village", 1, net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid.topology(
            new net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid(0, 0, 0, 0, 0, 0)).requiringMatchTemplate());
        assertTrue(fixture.recover().blockedMaps().containsKey("village"));
        assertFalse(fixture.transactions.loadAll().isEmpty());
        assertTrue(fixture.templates.exists("village", 1));
    }

    @Test
    void preservesOrphanPublishedRevisionForRecovery() throws Exception {
        var fixture = new Fixture(root);
        fixture.maps.save(MapFixtures.map("village", 1));
        fixture.publish(1);
        fixture.prepare(2);
        fixture.publish(2);

        fixture.recover();

        assertFalse(fixture.templates.exists("village", 2));
        assertTrue(fixture.transactions.loadAll().isEmpty());
        try (var records = Files.list(root.resolve("transactions/recovery/abandoned"))) {
            var record = records.findFirst().orElseThrow();
            var recoveryId = record.getFileName().toString().replace(".json", "");
            assertTrue(Files.exists(fixture.templates.recoveryDirectory(recoveryId).resolve("template/stem")));
            fixture.templates.delete("village", 1);
            assertFalse(fixture.templates.exists("village", 1));
            assertTrue(Files.exists(fixture.templates.recoveryDirectory(recoveryId).resolve("template/stem")));
        }
    }

    @Test
    void quarantinedRevisionCanBePublishedAgainAfterRecovery() throws Exception {
        var fixture = new Fixture(root);
        fixture.preparePublishedRevisionTwo();

        fixture.recover();

        assertFalse(fixture.templates.exists("village", 2));
        fixture.publish(2);
        assertTrue(fixture.templates.exists("village", 2));
    }

    @Test
    void clearsPreparedTransactionWithoutPublication() {
        var fixture = new Fixture(root);
        fixture.prepare(1);
        fixture.recover();
        assertTrue(fixture.transactions.loadAll().isEmpty());
    }

    @Test
    void clearsCompletedTransactionButRetainsPublishedRevision() throws Exception {
        var fixture = new Fixture(root);
        fixture.prepare(1);
        fixture.publish(1);
        fixture.maps.save(MapFixtures.map("village", 1));
        fixture.recover();
        assertTrue(fixture.templates.exists("village", 1));
        assertTrue(fixture.transactions.loadAll().isEmpty());
    }

    @Test
    void committedMapWithoutTemplateFailsVisibly() {
        var fixture = new Fixture(root);
        fixture.prepare(1);
        fixture.maps.save(MapFixtures.map("village", 1));
        assertTrue(fixture.recover().blockedMaps().containsKey("village"));
        assertFalse(fixture.transactions.loadAll().isEmpty());
    }

    private static class Fixture {
        final Path root;
        final MapRepository maps;
        final WorldTemplateStore templates;
        final MapSaveTransactionStore transactions;
        final net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore acoustics;

        Fixture(Path root) {
            this.root = root;
            maps = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService());
            templates = new WorldTemplateStore(root.resolve("templates"));
            transactions = new MapSaveTransactionStore(root.resolve("transactions"));
            acoustics = new net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore(root.resolve("acoustics"));
        }

        void prepare(long revision) {
            MapDefinition map = MapFixtures.map("village", revision);
            transactions.write(new MapSaveTransaction(map.id(), map.worldTemplateId(), revision,
                map, MapSaveTransaction.Stage.PREPARED));
        }

        void publish(long revision) throws Exception {
            Path dimension = Files.createDirectories(root.resolve("source/region"));
            Files.writeString(dimension.resolve("r.0.0.mca"), "region");
            templates.publish("village", revision, dimension.getParent(), "minecraft:overworld");
        }

        void publishDraftOne() throws Exception {
            prepare(1);
            publish(1);
            maps.saveDraft(MapFixtures.map("village", 1));
        }

        void preparePublishedRevisionTwo() throws Exception {
            maps.save(MapFixtures.map("village", 1));
            prepare(2);
            publish(2);
        }

        RecoveryReport recover() { return new MapSaveRecovery(maps, templates, acoustics, transactions).recover(); }
    }

    @Test void publishedMapMissingAcousticsStopsRecovery() throws Exception {
        var fixture = new Fixture(root);
        var map = MapFixtures.map("village", 1);
        fixture.transactions.write(new MapSaveTransaction(map.id(), map.worldTemplateId(), 1, map,
            MapSaveTransaction.SaveKind.PUBLISHED, MapSaveTransaction.Stage.TEMPLATE_PUBLISHED));
        fixture.publish(1);
        fixture.maps.save(map);
        assertTrue(fixture.recover().blockedMaps().containsKey("village"));
        assertFalse(fixture.transactions.loadAll().isEmpty());
    }

    @Test void publishedRecoveryKeepsCommittedAndAbandonedArtifacts() throws Exception {
        for (boolean committed : new boolean[]{false, true}) {
            var fixture = new Fixture(root.resolve(Boolean.toString(committed)));
            var map = MapFixtures.map("village", 1);
            fixture.transactions.write(new MapSaveTransaction(map.id(), map.worldTemplateId(), 1, map,
                MapSaveTransaction.SaveKind.PUBLISHED, MapSaveTransaction.Stage.ACOUSTICS_PUBLISHED));
            fixture.publish(1);
            var grid = new net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid(0, 0, 0, 0, 0, 0);
            fixture.acoustics.save("village", 1, net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid.topology(grid));
            if (committed) fixture.maps.save(map);
            fixture.recover();
            org.junit.jupiter.api.Assertions.assertEquals(committed, fixture.templates.exists("village", 1));
            org.junit.jupiter.api.Assertions.assertEquals(committed, fixture.acoustics.exists("village", 1));
            assertTrue(fixture.transactions.loadAll().isEmpty());
        }
    }

    @Test void committedDraftNeedsOnlyTemplate() throws Exception {
        var fixture = new Fixture(root);
        fixture.publishDraftOne();
        fixture.recover();
        assertTrue(fixture.templates.exists("village", 1));
        assertTrue(fixture.transactions.loadAll().isEmpty());
    }

    @Test void metadataRenameRemainsAuthoritativeWhenTheRepositoryCacheIsStale() throws Exception {
        var fixture = new Fixture(root);
        fixture.preparePublishedRevisionTwo();
        new MapStore(root.resolve("maps")).save(MapFixtures.map("village", 2));
        org.junit.jupiter.api.Assertions.assertEquals(1, fixture.maps.require("village").revision());
        fixture.recover();
        assertTrue(fixture.templates.exists("village", 2));
        org.junit.jupiter.api.Assertions.assertEquals(2, fixture.maps.require("village").revision());
    }

    @Test void unreadableMetadataCannotMakeRecoveryDeleteAPotentiallyCommittedArtifact() throws Exception {
        var fixture = new Fixture(root);
        fixture.prepare(2);
        fixture.publish(2);
        Files.createDirectories(root.resolve("maps/village"));
        Files.writeString(root.resolve("maps/village/map.json"), "{");
        assertTrue(fixture.recover().blockedMaps().containsKey("village"));
        assertTrue(fixture.templates.exists("village", 2));
        assertFalse(fixture.transactions.loadAll().isEmpty());
    }

    @Test
    void committedIdentitySurvivesInvalidGameplaySettings() throws Exception {
        var fixture = new Fixture(root);
        var map = MapFixtures.map("village", 1);
        fixture.prepare(1);
        fixture.publish(1);
        fixture.acoustics.save("village", 1, net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid.topology(
            new net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid(0, 0, 0, 0, 0, 0)));
        fixture.maps.save(map);
        Path metadata = root.resolve("maps/village/map.json");
        var json = com.google.gson.JsonParser.parseString(Files.readString(metadata)).getAsJsonObject();
        json.getAsJsonObject("gameDefaults").addProperty("voterTurnStepTicks", 0);
        Files.writeString(metadata, json.toString());

        fixture.recover();

        assertTrue(fixture.templates.exists("village", 1));
        assertTrue(fixture.transactions.loadAll().isEmpty());
        assertFalse(fixture.maps.loadProblems().isEmpty());
    }

    @Test
    void unreadableTransactionDoesNotStopIndependentRecovery() throws Exception {
        var fixture = new Fixture(root);
        fixture.publishDraftOne();
        Path malformed = root.resolve("transactions/broken.json");
        Files.writeString(malformed, "{ invalid transaction");

        var report = fixture.recover();

        assertTrue(report.recoveredMaps().contains("village"));
        assertTrue(report.blockedMaps().containsKey("broken"));
        assertTrue(Files.exists(malformed));
        assertTrue(fixture.templates.exists("village", 1));
        assertTrue(fixture.transactions.loadReport().problems().size() == 1);
    }

    @Test
    void recoveryRebindsItsVerifiedRequestAfterRetiringInlineAndArchivedJournals() throws Exception {
        for (boolean inline : new boolean[]{true, false}) {
            var fixture = new Fixture(root.resolve(Boolean.toString(inline)));
            var book = CartographyFixtures.book();
            var requested = MapFixtures.map("village", 1).withCartography(book);
            fixture.publish(1);
            fixture.maps.saveDraft(requested);
            var transaction = new MapSaveTransaction(requested.id(), requested.worldTemplateId(), 1, requested,
                MapSaveTransaction.Stage.TEMPLATE_PUBLISHED);
            if (inline) {
                var journal = Files.createDirectory(fixture.root.resolve("transactions")).resolve("village.json");
                Files.writeString(journal, MapJson.create().toJson(transaction));
            } else {
                fixture.transactions.write(transaction);
            }

            var recovery = new MapSaveRecovery(fixture.maps, fixture.templates, fixture.acoustics, fixture.transactions);
            assertFalse(recovery.recover().blockedMaps().containsKey(requested.id()));
            assertTrue(fixture.transactions.loadAll().isEmpty());

            var rebound = recovery.detached(requested.id(), requested).call().diagnostics();
            assertSame(requested, rebound.evidence(requested).receipt().definition());
            var changed = new net.methanium.veiled.map.cartography.model.CartographyDefinition(book.basePageId(),
                !book.automaticPageSelection(), book.fallback(), book.pages(), book.palette());
            var mismatched = requested.withCartography(changed);
            var rejected = recovery.detached(mismatched.id(), mismatched).call().diagnostics();
            assertNull(rejected.evidence(mismatched).receipt());
        }
    }
}
