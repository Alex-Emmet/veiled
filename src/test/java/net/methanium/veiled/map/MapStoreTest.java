package net.methanium.veiled.map;

import static net.methanium.veiled.map.fixtures.MapFixtures.map;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapJson;
import net.methanium.veiled.map.persistence.MapStore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigEditor;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.settings.GameSettingKey;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MapStoreTest {
    @TempDir Path root;

    private record GameConfigV3(long morningTicks, long freeDayTicks, long meetingPositioningTicks,
            long meetingTicks, long postNominationMinimumTicks, long voterTurnMinTicks, long voterTurnMaxTicks,
            long returnHomeTicks, long nightMinimumTicks, long positionGraceTicks,
            int configuredExecutionSlots, int deadYesVoteLimit, long gameEndTicks,
            long nominationDelayTicks, long executionPositioningTicks, long executionIntervalTicks,
            long nightResolutionPromptTicks, long eventSplashTicks) {}
    private record MapV3(int schemaVersion, String id, String displayName, String worldTemplateId,
            CircularPlayArea playArea, PositionRegion daySpawn, List<PlayerSlot> playerSlots,
            List<PositionRegion> executionPositions, GameConfigV3 gameDefaults, long revision) {}

    @Test
    void emptySlotIdentityIsStableAcrossLegacyLoadReorderAndSave() throws Exception {
        var draft = MapDraft.from(map("slot-identity", 1));
        while (!draft.playerSlots().isEmpty()) draft.removePlayerSlot(0);
        draft.addPlayerSlot();
        draft.addPlayerSlot();
        var store = new MapStore(root);
        store.saveDraft(draft.build(1));
        Path metadata = root.resolve("slot-identity/draft.json");
        var json = com.google.gson.JsonParser.parseString(Files.readString(metadata)).getAsJsonObject();
        for (var slot : json.getAsJsonArray("playerSlots")) slot.getAsJsonObject().remove("rowId");
        Files.writeString(metadata, json.toString());
        var first = store.loadAll().drafts().getFirst();
        var second = store.loadAll().drafts().getFirst();
        var identity = first.playerSlots().getFirst().rowId();
        assertTrue(identity != null);
        assertEquals(first.playerSlots(), second.playerSlots());
        assertTrue(!identity.equals(first.playerSlots().get(1).rowId()));
        var edited = MapDraft.from(first);
        edited.moveSlot(0, 1);
        store.saveDraft(edited.build(2));
        var reloaded = store.loadAll().drafts().getFirst();
        assertEquals(identity, reloaded.playerSlots().get(1).rowId());
        assertNull(reloaded.playerSlots().get(1).house());
        assertNull(reloaded.playerSlots().get(1).meetingSeat());
    }

    @Test
    void recoveryIdentityRequiresExactPositiveNumbersAndTextIdentifiers() throws Exception {
        MapStore store = new MapStore(root);
        Path directory = Files.createDirectories(root.resolve("identity"));
        Path metadata = directory.resolve("map.json");
        for (String revision : List.of("1.5", "\"1\"", "9223372036854775808", "-1", "null")) {
            Files.writeString(metadata, "{\"id\":\"identity\",\"worldTemplateId\":\"template\",\"revision\":" + revision + "}");
            assertThrows(java.io.IOException.class, () -> store.persistedIdentities("identity"), revision);
        }
        Files.writeString(metadata, "{\"id\":\"identity\",\"worldTemplateId\":123,\"revision\":2}");
        assertThrows(java.io.IOException.class, () -> store.persistedIdentities("identity"));
        Files.writeString(metadata, "{\"id\":\"identity\",\"worldTemplateId\":\"template\",\"revision\":2,\"artifactRevision\":1,\"gameDefaults\":false}");
        assertEquals(List.of(new MapStore.PersistedMapIdentity("identity", "template", 2, 1, "map.json")),
            store.persistedIdentities("identity"));
    }

    @Test
    void rejectsMismatchedDirectoryAndBrokenNeighborsWithoutChangingOrder() throws Exception {
        MapStore store = new MapStore(root);
        store.save(map("zulu", 1));
        store.save(map("alpha", 1));
        Files.createDirectories(root.resolve("missing"));
        Files.createDirectories(root.resolve("broken"));
        Files.writeString(root.resolve("broken/map.json"), "{");
        Files.createDirectories(root.resolve("wrong"));
        Files.writeString(root.resolve("wrong/map.json"), Files.readString(root.resolve("alpha/map.json")));

        assertEquals(List.of("alpha", "zulu"), store.loadAll().current().stream().map(MapDefinition::id).toList());
    }

    @Test
    void gameDefaultsRoundTrip() throws Exception {
        MapStore store = new MapStore(root);
        GameConfig custom = GameConfigEditor.set(GameConfigs.standard(), GameSettingKey.FREE_DAY_TICKS, "9000");
        custom = GameConfigEditor.set(custom, GameSettingKey.LOCATOR_BAR_MODE, "HEADS");
        MapDefinition original = withDefaults(map("custom", 1), custom);
        store.save(original);
        MapDefinition loaded = store.loadAll().current().getFirst();
        assertEquals(custom, loaded.gameDefaults());
    }

    @Test
    void schemaThreeMigrationDropsInertGraceAndKeepsFunctionalDurations() throws Exception {
        MapDefinition current = map("migrated", 3);
        GameConfig defaults = current.gameDefaults();
        GameConfigV3 legacy = new GameConfigV3(defaults.morningTicks(), defaults.freeDayTicks(),
            defaults.meetingPositioningTicks(), defaults.meetingTicks(), defaults.postNominationMinimumTicks(),
            defaults.voterTurnMinTicks(), defaults.voterTurnMaxTicks(), defaults.returnHomeTicks(),
            defaults.nightMinimumTicks(), 7_200,
            defaults.configuredExecutionSlots(), defaults.deadYesVoteLimit(), defaults.gameEndTicks(),
            defaults.nominationDelayTicks(), defaults.executionPositioningTicks(), defaults.executionIntervalTicks(),
            defaults.triggeredPromptTimeoutTicks(), defaults.eventSplashTicks());
        MapV3 old = new MapV3(3, current.id(), current.displayName(), current.worldTemplateId(), (CircularPlayArea) current.playArea(),
            current.daySpawn(), current.playerSlots(), current.executionPositions(), legacy, current.revision());
        Path directory = root.resolve("migrated");
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("map.json"), net.methanium.veiled.map.persistence.MapJson.create().toJson(old));

        MapDefinition migrated = new MapStore(root).loadAll().current().getFirst();

        assertEquals(MapDefinition.CURRENT_SCHEMA, migrated.schemaVersion());
        assertEquals(0, migrated.gameDefaults().positionCorrectionGraceTicks());
        assertEquals(defaults.meetingTicks(), migrated.gameDefaults().meetingTicks());
        assertEquals(defaults.returnHomeTicks(), migrated.gameDefaults().returnHomeTicks());
        assertEquals(5, migrated.gameDefaults().voterTurnStepTicks());
    }

    @Test
    void existingMapsInheritMissingMeetingLimitsAndKeepSavedTimings() throws Exception {
        MapStore store = new MapStore(root);
        var defaults = net.methanium.veiled.config.model.GameConfigBuilder.from(GameConfigs.standard());
        defaults.nominationDelayTicks = 600;
        defaults.voterTurnMinTicks = 100;
        defaults.voterTurnMaxTicks = 200;
        store.save(withDefaults(map("existing", 1), defaults.build()));
        Path path = root.resolve("existing/map.json");
        var json = com.google.gson.JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        var gameDefaults = json.getAsJsonObject("gameDefaults");
        for (String key : List.of("maxNominationsByPlayer", "maxNominationsOfPlayer",
                "maxEarlyEndCallsByPlayer", "earlyEndVoteTicks", "defenderVoiceGain", "locatorBarMode")) gameDefaults.remove(key);
        Files.writeString(path, json.toString());

        assertEquals(defaults.build(), store.loadAll().current().getFirst().gameDefaults());
    }


    @Test void schemaFourDerivesBoundsFromMarkersAndSchemaFivePersistsOverrides() throws Exception {
        var original = map("vertical", 1);
        var json = MapJson.create().toJsonTree(original).getAsJsonObject();
        json.addProperty("schemaVersion", 4);
        json.remove("verticalBounds");
        json.getAsJsonObject("daySpawn").addProperty("y", 90.5);
        Files.createDirectories(root.resolve("vertical"));
        Files.writeString(root.resolve("vertical/map.json"), json.toString());
        var store = new MapStore(root);
        var migrated = store.loadAll().current().getFirst();
        assertEquals(MapDefinition.CURRENT_SCHEMA, migrated.schemaVersion());
        assertEquals(new VerticalPlayBounds(54, 100), migrated.verticalBounds());
        var draft = MapDraft.from(migrated);
        draft.setVerticalBounds(new VerticalPlayBounds(40, 120));
        store.save(draft.build(2));
        assertEquals(draft.build(2), store.loadAll().current().getFirst());
    }

    @Test
    void missingSettingsMigrateWithoutDiscardingMap() throws Exception {
        MapStore store = new MapStore(root);
        MapDefinition original = map("village", 1);
        store.save(original);
        Path path = root.resolve("village/map.json");
        var json = com.google.gson.JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        var defaults = json.getAsJsonObject("gameDefaults");
        defaults.remove("voterTurnStepTicks");
        defaults.remove("nominationReturnToSeatsTicks");
        Files.writeString(path, json.toString());

        var loaded = store.loadAll();
        assertEquals(1, loaded.current().size());
        assertEquals(original.gameDefaults().voterTurnStepTicks(), loaded.current().getFirst()
            .gameDefaults().voterTurnStepTicks());
        assertTrue(loaded.problems().isEmpty());
    }

    @Test
    void invalidSavedSettingIsNotReplacedByDefault() throws Exception {
        MapStore store = new MapStore(root);
        store.save(map("invalid", 1));
        Path path = root.resolve("invalid/map.json");
        var json = com.google.gson.JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        json.getAsJsonObject("gameDefaults").addProperty("voterTurnStepTicks", 0);
        Files.writeString(path, json.toString());

        var result = store.loadAll();
        assertTrue(result.current().isEmpty());
        assertEquals(0, result.problems().getFirst().parsed().gameDefaults().voterTurnStepTicks());
    }

    @Test
    void malformedMetadataRemainsDiscoverable() throws Exception {
        Path directory = root.resolve("broken");
        Files.createDirectories(directory);
        Path file = directory.resolve("map.json");
        Files.writeString(file, "{ invalid json");

        var result = new MapStore(root).loadAll();
        assertTrue(result.current().isEmpty());
        assertEquals(1, result.problems().size());
        assertEquals("broken", result.problems().getFirst().id());
        assertNull(result.problems().getFirst().parsed());
        assertTrue(Files.exists(file));
    }

    @Test
    void deletionQuarantinesPublishedAndDraftMetadataTogether() throws Exception {
        MapStore store = new MapStore(root.resolve("maps"));
        store.save(map("village", 1));
        store.saveDraft(map("village", 2));
        String quarantineId = "a1b2c3d4-e5f6-7890-abcd-ef0123456789";

        store.quarantineDelete("village", quarantineId);

        assertTrue(Files.notExists(root.resolve("maps/village")));
        assertTrue(Files.isRegularFile(root.resolve("map-recovery/deletions")
            .resolve(quarantineId).resolve("village/map.json")));
        assertTrue(Files.isRegularFile(root.resolve("map-recovery/deletions")
            .resolve(quarantineId).resolve("village/draft.json")));
    }

    private static MapDefinition withDefaults(MapDefinition map, GameConfig defaults) {
        return new MapDefinition(map.schemaVersion(), map.id(), map.displayName(), map.worldTemplateId(),
            map.playArea(), map.daySpawn(), map.playerSlots(), map.executionPositions(), defaults, map.revision(),
            map.meetingArea());
    }
}
