package net.methanium.veiled.game.role.protection;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.mechanics.status.StatusLifetime;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleScores;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.definition.RoleTextKeys;
import net.methanium.veiled.game.content.role.definition.Team;

class ExecutionSurvivalTest {
    @Test
    void pardonedExecutionIsRecordedButDoesNotBecomeExecutionDeath() {
        var session = TestSessionFactory.createConfiguredRoles("pardoner", "saint", "mourner");
        var pardoner = session.players().stream().filter(player -> player.role().definition().id().equals("pardoner"))
            .findFirst().orElseThrow();
        var saint = session.players().stream().filter(player -> player.role().definition().id().equals("saint"))
            .findFirst().orElseThrow();
        var mourner = session.players().stream().filter(player -> player.role().definition().id().equals("mourner"))
            .findFirst().orElseThrow();
        PlayerTestAccess.setRole(saint, new RoleInstance(new RoleDefinition("good_accomplice", RoleTextKeys.NONE, Team.GOOD,
            RoleArchetype.ACCOMPLICE, java.util.List.of(), RosterModifiers.NONE, java.util.List.of(),
            java.util.List.of(), java.util.List.of(), java.util.List.of(), java.util.List.of(), RoleScores.UNSCORED,
            RoleSetupHooks.NONE, java.util.List.of(), java.util.List.of())));
        PlayerTestAccess.addAbility(mourner, new AbilityInstance(AbilityRegistry.get("mourner_poison")));
        TestSessionFactory.applyStatus(session, new StatusApplication(pardoner.id(), saint.id(),
            CoreStatuses.PARDONER_PROTECTION, 1, new StatusLifetime.EndOfDay(1)));
        session.committedEffects().addPardon(new net.methanium.veiled.game.mechanics.effect.ExecutionPardonEffect(
            new net.methanium.veiled.game.mechanics.effect.CommittedEffectSource(pardoner.id(), pardoner.roleGeneration(),
                java.util.UUID.randomUUID(), "pardoner", "pardoner_choose", Team.GOOD, RoleArchetype.VILLAGER),
            saint.id(), 1));

        var execution = session.executePlayerRecord(saint.id());

        assertNotNull(execution);
        assertFalse(execution.died());
        assertTrue(saint.alive());
        assertTrue(session.ledger().executions().contains(execution));
        assertFalse(session.ledger().hadSuccessfulExecution(session.round()));
        assertFalse(session.statuses().find(pardoner, CoreStatuses.POISONED, mourner.id()).isPresent());
    }
}
