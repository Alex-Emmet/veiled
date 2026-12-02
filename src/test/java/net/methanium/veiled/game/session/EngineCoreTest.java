package net.methanium.veiled.game.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.meeting.board.BoardEntry;
import net.methanium.veiled.game.mechanics.meeting.board.BoardUpdate;
import net.methanium.veiled.game.mechanics.meeting.board.ExecutionBoard;
import net.methanium.veiled.game.knowledge.memory.MemoryKey;
import net.methanium.veiled.game.knowledge.memory.RuntimeMemory;

class EngineCoreTest {
    @Test
    void runtimeMemoryKeepsTypedValues() {
        RuntimeMemory memory = new RuntimeMemory();
        MemoryKey<UUID> key = new MemoryKey<>("target", UUID.class);
        UUID value = UUID.randomUUID();

        memory.set(key, value);

        assertEquals(value, memory.get(key).orElseThrow());
    }

    @Test
    void abilityUsesResetAfterConsumption() {
        AbilityDefinition definition = new AbilityDefinition(
            "test", "", "", AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT,
            ResolutionTiming.NIGHT_END, ResolutionStep.CONTROL, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, UseResetPolicy.EACH_NIGHT, OwnerLifePolicy.ALIVE_ONLY,
            PendingActionDeathPolicy.CANCEL_ON_DEATH, 1, TargetRules.NONE, (context, intent, effects) -> true);
        AbilityInstance ability = new AbilityInstance(definition);

        ability.consume();
        assertTrue(!ability.hasUses());
        ability.resetUses();
        assertTrue(ability.hasUses());
    }

    @Test
    void boardTieDoesNotReplaceOccupant() {
        ExecutionBoard board = new ExecutionBoard(1);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        assertTrue(board.consider(new BoardEntry(first, 2, 0)) instanceof BoardUpdate.Added);
        assertTrue(board.consider(new BoardEntry(second, 2, 1)) instanceof BoardUpdate.Rejected);
        assertEquals(first, board.executionOrder().getFirst().nominee());
    }

    @Test
    void equalScoresExecuteInNominationOrder() {
        var board = new ExecutionBoard(3);
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID charlie = UUID.randomUUID();
        board.consider(new BoardEntry(alice, 8, 21L));
        board.consider(new BoardEntry(bob, 8, 17L));
        board.consider(new BoardEntry(charlie, 9, 30L));
        assertEquals(java.util.List.of(charlie, bob, alice), board.executionOrder().stream()
            .map(BoardEntry::nominee).toList());
    }

    @Test
    void removingBoardOccupantFreesExecutionSlot() {
        ExecutionBoard board = new ExecutionBoard(1);
        UUID dead = UUID.randomUUID();
        UUID living = UUID.randomUUID();

        board.consider(new BoardEntry(dead, 3, 0));

        assertTrue(board.remove(dead));
        assertTrue(board.consider(new BoardEntry(living, 1, 1)) instanceof BoardUpdate.Added);
        assertEquals(living, board.executionOrder().getFirst().nominee());
    }
}
