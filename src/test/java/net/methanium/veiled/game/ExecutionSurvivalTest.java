package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.action.StatusApplication;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.core.CoreStatuses;
import net.methanium.veiled.game.status.StatusLifetime;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleScores;
import net.methanium.veiled.game.role.RoleSetupHooks;
import net.methanium.veiled.game.role.RosterModifiers;
import net.methanium.veiled.game.role.RoleTextKeys;
import net.methanium.veiled.game.role.Team;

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
        saint.setRole(new RoleInstance(new RoleDefinition("good_accomplice", RoleTextKeys.NONE, Team.GOOD,
            RoleArchetype.ACCOMPLICE, java.util.List.of(), RosterModifiers.NONE, java.util.List.of(),
            java.util.List.of(), java.util.List.of(), java.util.List.of(), java.util.List.of(), RoleScores.UNSCORED,
            RoleSetupHooks.NONE, java.util.List.of(), java.util.List.of())));
        mourner.abilities().add(new AbilityInstance(AbilityRegistry.get("mourner_poison")));
        TestSessionFactory.applyStatus(session, new StatusApplication(pardoner.id(), saint.id(),
            CoreStatuses.PARDONER_PROTECTION, 1, new StatusLifetime.EndOfDay(1)));
        session.committedEffects().addPardon(new net.methanium.veiled.game.effect.ExecutionPardonEffect(
            new net.methanium.veiled.game.effect.CommittedEffectSource(pardoner.id(), pardoner.roleGeneration(),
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
