package net.methanium.veiled.game.role.protection;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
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
    void committedDayChoiceRecordsPublicAction() {
        var session = net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.session("moonchild", "monk", "imp", "chef");
        net.methanium.veiled.game.session.state.SessionTestAccess.beginFreeDay(session, 0);
        var moonchild = session.players().getFirst();
        var target = session.players().get(1);
        session.executePlayer(moonchild.id());
        var choice = session.choices().pending().getFirst();
        session.answerPrompt(moonchild.id(), choice.id(), new AbilityTarget.PlayerTarget(target.id()));

        assertEquals(1, session.ledger().publicActions().size());
        var action = session.ledger().publicActions().getFirst();
        assertEquals("moonchild_choice", action.abilityId());
        assertEquals(new AbilityTarget.PlayerTarget(target.id()), action.target());
        assertTrue(target.alive());

        var view = new PlayerViewService().build(session, target.id());
        assertEquals(ActionPresentationRegistry.MOONCHILD_CHOICE, view.publicActions().getFirst().presentationId());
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
        PlayerTestAccess.setRole(owner, new RoleInstance(RoleRegistry.get("moonchild")));
        PlayerTestAccess.setRole(target, new RoleInstance(goodRole()));
        PlayerTestAccess.addAbility(owner, new AbilityInstance(AbilityRegistry.get("moonchild_choice")));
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
