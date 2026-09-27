package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.PromptVisibility;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.prompt.PendingAbilityPrompt;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RosterModifiers;
import net.methanium.veiled.game.role.RoleSetupHooks;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.core.CoreContent;
import net.methanium.veiled.game.presentation.ActionPresentationRegistry;
import net.methanium.veiled.network.PlayerViewService;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;

class MoonchildTest {
    @BeforeEach
    void setup() {
        CoreContent.initialize();
    }

    @Test
    void choiceRecordsPublicAction() {
        GameSession session = session();
        GamePlayer moonchild = session.players().getFirst();
        GamePlayer target = session.players().get(1);
        moonchild.setRole(new RoleInstance(RoleRegistry.get("moonchild")));
        target.setRole(new RoleInstance(goodRole()));
        moonchild.abilities().add(new AbilityInstance(AbilityRegistry.get("moonchild_choice")));
        moonchild.markDead();
        var ability = moonchild.abilities().getFirst();
        var death = new GameEvent.PlayerDied(new DeathRecord(
            moonchild.id(), DeathCause.ABILITY, 1, MatchPhase.MORNING, List.of()));
        UUID promptId = UUID.randomUUID();
        session.prompts().openBatch(List.of(
            new PendingAbilityPrompt(promptId, moonchild.id(), ability.instanceId(), death,
                TargetSpec.player(true, false), PromptVisibility.PUBLIC, 100),
            new PendingAbilityPrompt(UUID.randomUUID(), moonchild.id(), ability.instanceId(), death,
                TargetSpec.player(true, false), PromptVisibility.PUBLIC, 100)
        ));

        session.prompts().answer(moonchild.id(), promptId, new AbilityTarget.PlayerTarget(target.id()));
        var secondPrompt = session.prompts().pending().stream()
            .filter(prompt -> !prompt.promptId().equals(promptId)).findFirst().orElseThrow();
        session.prompts().answer(moonchild.id(), secondPrompt.promptId(), new AbilityTarget.PlayerTarget(target.id()));
        assertFalse(session.prompts().hasPending());

        assertEquals(2, session.ledger().publicActions().size());
        assertEquals("moonchild_choice", session.ledger().publicActions().getFirst().abilityId());
        var selected = (AbilityTarget.PlayerTarget) session.ledger().publicActions().getFirst().target();
        assertEquals(target.id(), selected.playerId());

        var view = new PlayerViewService().build(session, target.id());
        var publicAction = view.publicActions().getFirst();
        assertEquals(ActionPresentationRegistry.MOONCHILD_CHOICE, publicAction.presentationId());
    }

    @Test
    void disconnectedMoonchildRecoversAtTimeout() {
        GameSession session = session();
        GamePlayer moonchild = session.players().getFirst();
        GamePlayer target = session.players().get(1);
        moonchild.setRole(new RoleInstance(RoleRegistry.get("moonchild")));
        target.setRole(new RoleInstance(goodRole()));
        moonchild.abilities().add(new AbilityInstance(AbilityRegistry.get("moonchild_choice")));
        moonchild.markDead();
        moonchild.setConnected(false);
        var death = new GameEvent.PlayerDied(new DeathRecord(
            moonchild.id(), DeathCause.ABILITY, 1, MatchPhase.MORNING, List.of()));
        session.resolveEvent(death);
        long deadline = session.prompts().pending().iterator().next().timeoutTick();

        session.prompts().tick(deadline);

        assertFalse(session.prompts().hasPending());
        assertEquals(1, session.ledger().publicActions().size());
    }

    @Test
    void disconnectedMoonchildPromptIsResolvedBeforeReconnect() {
        GameSession session = session();
        GamePlayer moonchild = session.players().getFirst();
        GamePlayer target = session.players().get(1);
        moonchild.setRole(new RoleInstance(RoleRegistry.get("moonchild")));
        target.setRole(new RoleInstance(goodRole()));
        moonchild.abilities().add(new AbilityInstance(AbilityRegistry.get("moonchild_choice")));
        moonchild.markDead();
        moonchild.setConnected(false);
        session.resolveEvent(new GameEvent.PlayerDied(new DeathRecord(
            moonchild.id(), DeathCause.ABILITY, 1, MatchPhase.MORNING, List.of())));
        var prompt = session.prompts().pending().iterator().next();
        session.prompts().tick(prompt.timeoutTick());
        moonchild.setConnected(true);
        assertFalse(session.prompts().hasPending());
    }

    private static RoleDefinition goodRole() {
        return new RoleDefinition("test_good", "", "", Team.GOOD, RoleArchetype.VILLAGER, List.of(),
            RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE, List.of(), List.of());
    }

    private static GameSession session() {
        List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID());
        var rosterConfiguration = new net.methanium.veiled.game.role.RosterConfiguration(
            new RosterCounts(2, 0, 0, 0), TestSessionFactory.allRoleIds());
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            1, 1.0, 1, 1, 1, 1, 1, 1, 1, 1);
        var roster = new RoleRoster(Map.of(), List.of(), new RosterCounts(2, 0, 0, 0));
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "test", "minecraft:overworld", null, null,
            List.of(), List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), net.methanium.veiled.config.GameConfigs.standard(), 0);
        return TestSessionFactory.create(MatchId.create(), config, rosterConfiguration, ids, map, roster);
    }
}
