package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityAvailabilityContext;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.action.ResolutionContext;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleModifierBinding;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RoleScores;
import net.methanium.veiled.game.role.RoleSetupHooks;
import net.methanium.veiled.game.role.RosterModifiers;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.information.registration.RegistrationIdentity;

class GamblerTest {
    @BeforeEach
    void initializeContent() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void correctGuessKeepsGamblerAlive() {
        GameSession session = TestSessionFactory.create(5);
        var gambler = session.players().getFirst();
        var target = session.players().get(1);
        gambler.setRole(new RoleInstance(RoleRegistry.get("gambler")));
        target.setRole(new RoleInstance(RoleRegistry.get("monk")));
        AbilityInstance ability = new AbilityInstance(AbilityRegistry.get("gambler_guess"));
        gambler.abilities().add(ability);

        resolve(session, gambler.id(), ability, target.id(), "monk");

        assertTrue(gambler.alive());
    }

    @Test
    void incorrectGuessKillsGambler() {
        GameSession session = TestSessionFactory.create(5);
        var gambler = session.players().getFirst();
        var target = session.players().get(1);
        gambler.setRole(new RoleInstance(RoleRegistry.get("gambler")));
        target.setRole(new RoleInstance(RoleRegistry.get("monk")));
        AbilityInstance ability = new AbilityInstance(AbilityRegistry.get("gambler_guess"));
        gambler.abilities().add(ability);

        resolve(session, gambler.id(), ability, target.id(), "chef");

        assertFalse(gambler.alive());
    }

    @Test
    void guessIsUnavailableOnFirstNightAndAfterDeath() {
        GameSession session = TestSessionFactory.create(5);
        var gambler = session.players().getFirst();
        gambler.setRole(new RoleInstance(RoleRegistry.get("gambler")));
        AbilityInstance ability = new AbilityInstance(AbilityRegistry.get("gambler_guess"));
        gambler.abilities().add(ability);
        var available = ability.definition().availabilityRule();

        assertFalse(available.available(new AbilityAvailabilityContext(session, gambler, ability, null)));
        session.advanceRound();
        assertTrue(available.available(new AbilityAvailabilityContext(session, gambler, ability, null)));
        gambler.markDead();
        assertFalse(gambler.alive());
        assertEquals(net.methanium.veiled.game.ability.OwnerLifePolicy.ALIVE_ONLY,
            ability.definition().ownerLifePolicy());
    }

    @Test
    void guessUsesTargetsRegisteredRole() {
        GameSession session = TestSessionFactory.create(5);
        var gambler = session.players().getFirst();
        var target = session.players().get(1);
        gambler.setRole(new RoleInstance(RoleRegistry.get("gambler")));
        target.setRole(new RoleInstance(roleRegisteredAsChef()));
        AbilityInstance ability = new AbilityInstance(AbilityRegistry.get("gambler_guess"));
        gambler.abilities().add(ability);

        assertEquals("chef", session.registration().resolve(gambler.id(), target.id()).roleId());
        resolve(session, gambler.id(), ability, target.id(), "chef");

        assertTrue(gambler.alive());
    }

    private static RoleDefinition roleRegisteredAsChef() {
        var registration = (net.methanium.veiled.game.information.registration.RegistrationModifier)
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
            new ResolutionContext(session, ability, null), intent, effects));
        new net.methanium.veiled.game.action.EffectResolver(session).apply(
            List.of(new AbilityResolution(ability, intent, effects, true)), DeathCause.ABILITY);
    }
}
