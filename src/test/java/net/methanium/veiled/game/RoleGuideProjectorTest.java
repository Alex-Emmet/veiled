package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.network.RoleGuideProjector;
import net.methanium.veiled.game.information.GrimoireEntry;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.KnowledgeEntry;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.network.view.RoleGuideCategory;
import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.server.HandStateService;
import net.methanium.veiled.game.player.GamePlayer;

class RoleGuideProjectorTest {
    private GameSession session;
    private net.methanium.veiled.game.player.GamePlayer viewer;

    @BeforeEach
    void setup() {
        net.methanium.veiled.game.ability.AbilityRegistry.initialize();
        net.methanium.veiled.game.role.RoleRegistry.initialize();
        List<UUID> ids = List.of(UUID.randomUUID());
        var preset = new ArchetypePreset("test", Map.of(1, new RosterCounts(1, 0, 0, 0)), Set.of("chef", "monk"));
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1.0, 1, 1, 1, 1, 1, 1, 1, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "test", "minecraft:overworld", null, null,
            List.of(), List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), net.methanium.veiled.config.GameConfigs.standard(), 0);
        var players = new java.util.LinkedHashMap<UUID, GamePlayer>();
        ids.forEach(id -> players.put(id, new GamePlayer(id, 1)));
        session = new GameSession(net.methanium.veiled.game.MatchId.create(), new FakeMatchHost(), config, preset,
            map, players, new RoleRoster(Map.of(), List.of(), new RosterCounts(1, 0, 0, 0)), 0L,
            new HandStateService(), MatchAuditStore.defaultStore(), net.methanium.veiled.game.ContentCatalog.fromRegistries(),
            Set.of("chef"));
        viewer = session.players().getFirst();
        viewer.setRole(new RoleInstance(net.methanium.veiled.game.role.RoleRegistry.get("chef")));
    }

    @Test
    void possibleAndExistingRolesRemainSeparate() {
        var entries = RoleGuideProjector.project(session, viewer, "chef");
        assertEquals(RoleGuideCategory.POSSIBLE, category(entries, "chef"));
        assertEquals(RoleGuideCategory.EXISTING, category(entries, "monk"));
    }

    @Test
    void latestGrimoireControlsGrimoireSection() {
        viewer.knowledge().add(grimoireKnowledge("chef"));
        viewer.knowledge().add(grimoireKnowledge("monk"));
        var entries = RoleGuideProjector.project(session, viewer, "chef");
        assertEquals(RoleGuideCategory.GRIMOIRE, category(entries, "monk"));
        assertNotEquals(RoleGuideCategory.GRIMOIRE, category(entries, "chef"));
    }

    @Test
    void uncertainPairsDoNotBecomeGrimoire() {
        viewer.knowledge().add(new KnowledgeEntry(ObservationType.CUSTOM, null,
            InformationValue.roles(List.of("monk", "poisoner")), "dreamer"));
        var entries = RoleGuideProjector.project(session, viewer, "chef");
        assertNotEquals(RoleGuideCategory.GRIMOIRE, category(entries, "monk"));
        assertNotEquals(RoleGuideCategory.GRIMOIRE, category(entries, "poisoner"));
    }

    @Test
    void falseGrimoireRoleIsNotGuessableOutsideEffectivePool() {
        viewer.knowledge().add(grimoireKnowledge("monk"));
        var entry = RoleGuideProjector.project(session, viewer, "chef").stream()
            .filter(value -> value.role().id().equals("monk")).findFirst().orElseThrow();
        assertEquals(RoleGuideCategory.GRIMOIRE, entry.category());
        assertFalse(entry.guessable());
    }

    private static KnowledgeEntry grimoireKnowledge(String roleId) {
        return new KnowledgeEntry(ObservationType.CUSTOM, null, InformationValue.grimoire(List.of(
            new GrimoireEntry(UUID.randomUUID(), roleId, "GOOD", "VILLAGER", true, List.of()))), "spy");
    }

    private static RoleGuideCategory category(List<net.methanium.veiled.network.view.RoleGuideEntryView> entries,
            String roleId) {
        return entries.stream().filter(entry -> entry.role().id().equals(roleId)).findFirst().orElseThrow().category();
    }
}
