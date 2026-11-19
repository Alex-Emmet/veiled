package net.methanium.veiled.game.role.protection;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.prompt.PendingAbilityPrompt;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.core.CoreContent;
import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;
import net.methanium.veiled.network.projection.gameplay.PlayerViewService;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;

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
    void disconnectedMoonchildRecoversAtFinalCheckpoint() {
        var fixture = disconnectedMoonchild();
        var session = fixture.session();
        var moonchild = fixture.owner();
        var death = new GameEvent.PlayerDied(new DeathRecord(
            moonchild.id(), DeathCause.ABILITY, 1, MatchPhase.MORNING, List.of()));
        session.resolveEvent(death);
        assertEquals(1, session.choices().pending().size());
        session.choices().closeBoundary();
        session.resolution().pump();

        assertFalse(session.prompts().hasPending());
        assertEquals(1, session.ledger().publicActions().size());
    }

    @Test
    void disconnectedMoonchildPromptIsResolvedBeforeReconnect() {
        var fixture = disconnectedMoonchild();
        var session = fixture.session();
        var moonchild = fixture.owner();
        session.resolveEvent(new GameEvent.PlayerDied(new DeathRecord(
            moonchild.id(), DeathCause.ABILITY, 1, MatchPhase.MORNING, List.of())));
        session.choices().closeBoundary();
        session.resolution().pump();
        moonchild.setConnected(true);
        assertFalse(session.prompts().hasPending());
        assertTrue(session.choices().pending().isEmpty());
    }

    private record Fixture(GameSession session, GamePlayer owner, GamePlayer target) {}

    private static Fixture disconnectedMoonchild() {
        var session = session();
        var owner = session.players().getFirst();
        var target = session.players().get(1);
        owner.setRole(new RoleInstance(RoleRegistry.get("moonchild")));
        target.setRole(new RoleInstance(goodRole()));
        owner.abilities().add(new AbilityInstance(AbilityRegistry.get("moonchild_choice")));
        owner.markDead();
        owner.setConnected(false);
        return new Fixture(session, owner, target);
    }

    private static RoleDefinition goodRole() {
        return new RoleDefinition("test_good", "", "", Team.GOOD, RoleArchetype.VILLAGER, List.of(),
            RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE, List.of(), List.of());
    }

    private static GameSession session() {
        List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID());
        var rosterConfiguration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(
            new RosterCounts(2, 0, 0, 0), TestSessionFactory.allRoleIds());
        var config = TestSessionFactory.fastConfig().build();
        var roster = new RoleRoster(Map.of(), List.of(), new RosterCounts(2, 0, 0, 0));
        var map = TestSessionFactory.testMap();
        return TestSessionFactory.create(MatchId.create(), config, rosterConfiguration, ids, map, roster);
    }
}
