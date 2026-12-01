package net.methanium.veiled.game.role.protection;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.death.life.*;
import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityContext;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleModifierBinding;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.definition.RoleScores;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationIdentity;

class GamblerTest {
    @BeforeEach
    void initializeContent() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void correctGuessKeepsGamblerAlive() {
        var fixture = monkGuess();
        var session = fixture.session();
        var gambler = fixture.gambler();
        var target = fixture.target();
        var ability = fixture.ability();

        resolve(session, gambler.id(), ability, target.id(), "monk");

        assertTrue(gambler.alive());
    }

    @Test
    void incorrectGuessKillsGambler() {
        var fixture = monkGuess();
        var session = fixture.session();
        var gambler = fixture.gambler();
        var target = fixture.target();
        var ability = fixture.ability();

        resolve(session, gambler.id(), ability, target.id(), "chef");

        assertFalse(gambler.alive());
    }

    @Test
    void guessIsUnavailableOnFirstNightAndAfterDeath() {
        GameSession session = TestSessionFactory.create(5);
        var gambler = session.players().getFirst();
        PlayerTestAccess.setRole(gambler, new RoleInstance(RoleRegistry.get("gambler")));
        AbilityInstance ability = new AbilityInstance(AbilityRegistry.get("gambler_guess"));
        PlayerTestAccess.addAbility(gambler, ability);
        var available = ability.definition().availabilityRule();

        assertFalse(available.available(new AbilityAvailabilityContext(session, gambler, ability, null)));
        SessionTestAccess.advanceRound(session);
        assertTrue(available.available(new AbilityAvailabilityContext(session, gambler, ability, null)));
        gambler.markDead();
        assertFalse(gambler.alive());
        assertEquals(net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy.ALIVE_ONLY,
            ability.definition().ownerLifePolicy());
    }

    @Test
    void guessUsesTargetsRegisteredRole() {
        GameSession session = TestSessionFactory.create(5);
        var gambler = session.players().getFirst();
        var target = session.players().get(1);
        PlayerTestAccess.setRole(gambler, new RoleInstance(RoleRegistry.get("gambler")));
        PlayerTestAccess.setRole(target, new RoleInstance(roleRegisteredAsChef()));
        AbilityInstance ability = new AbilityInstance(AbilityRegistry.get("gambler_guess"));
        PlayerTestAccess.addAbility(gambler, ability);

        assertEquals("chef", session.registration().resolve(gambler.id(), target.id()).roleId());
        resolve(session, gambler.id(), ability, target.id(), "chef");

        assertTrue(gambler.alive());
    }

    private record GuessFixture(GameSession session, net.methanium.veiled.game.participant.player.GamePlayer gambler,
            net.methanium.veiled.game.participant.player.GamePlayer target, AbilityInstance ability) {}

    private static GuessFixture monkGuess() {
        var session = TestSessionFactory.create(5);
        var gambler = session.players().getFirst();
        var target = session.players().get(1);
        PlayerTestAccess.setRole(gambler, new RoleInstance(RoleRegistry.get("gambler")));
        PlayerTestAccess.setRole(target, new RoleInstance(RoleRegistry.get("monk")));
        var ability = new AbilityInstance(AbilityRegistry.get("gambler_guess"));
        PlayerTestAccess.addAbility(gambler, ability);
        return new GuessFixture(session, gambler, target, ability);
    }

    private static RoleDefinition roleRegisteredAsChef() {
        var registration = (net.methanium.veiled.game.knowledge.information.registration.RegistrationModifier)
            (context, current) -> java.util.List.of(new RegistrationIdentity("chef", Team.GOOD,
                RoleArchetype.VILLAGER));
        return new RoleDefinition("registered_as_chef", "", "", Team.GOOD, RoleArchetype.VILLAGER,
            List.of(), RosterModifiers.NONE, List.of(), List.of(), List.of(),
            List.of(RoleModifierBinding.aliveOnly("registered_as_chef_registration", registration)), List.of(), RoleScores.UNSCORED,
            RoleSetupHooks.NONE, List.of(), List.of());
    }

    private static void resolve(GameSession session, java.util.UUID gamblerId, AbilityInstance ability,
            java.util.UUID targetId, String guessedRole) {
        var intent = new AbilityIntent(gamblerId, ability.instanceId(),
            new AbilityTarget.PlayerRoleGuessTarget(targetId, guessedRole));
        var effects = new ResolutionAccumulator();
        assertTrue(ability.definition().effect().resolve(
            new ResolutionContext(session, ability, null, net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(session.player(gamblerId))), intent, effects));
        new net.methanium.veiled.game.mechanics.action.resolution.EffectResolver(session).apply(
            List.of(new AbilityResolution(ability, intent, effects, true)), DeathCause.ABILITY);
    }
}
