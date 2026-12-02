package net.methanium.veiled.game.role.voting;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.content.core.roles.state.DemagogueProgress;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.meeting.NominationRecord;
import net.methanium.veiled.game.history.role.RoleSnapshot;
import net.methanium.veiled.game.participant.player.GamePlayer;

class DemagogueTest {
    @Test
    void onlyDistinctNominatedExecutedPlayersCount() {
        var session = ExpandedRoleTestSupport.session("demagogue", "monk", "soldier", "spy", "imp");
        var demagogue = session.players().getFirst();
        GamePlayer first = session.players().get(1);
        GamePlayer second = session.players().get(2);

        long firstNomination = nominate(session, demagogue, first);
        long secondNomination = nominate(session, demagogue, second);
        long repeatedNomination = nominate(session, demagogue, first);

        triggerExecution(session, first, firstNomination);
        assertEquals(1, progress(demagogue).count());

        // A new nomination of the same player does not increase the distinct count.
        triggerExecution(session, first, repeatedNomination);
        assertEquals(1, progress(demagogue).count());

        triggerExecution(session, second, secondNomination);
        assertEquals(2, progress(demagogue).count());
    }

    @Test
    void nominationsByOtherPlayersDoNotCount() {
        var session = ExpandedRoleTestSupport.session("demagogue", "monk", "soldier", "spy", "imp");
        var demagogue = session.players().getFirst();
        GamePlayer other = session.players().get(3);
        GamePlayer nominee = session.players().get(1);

        long nomination = nominate(session, other, nominee);

        var ability = ExpandedRoleTestSupport.ability(demagogue, "demagogue_execution_qualify");
        var role = nominee.role().definition();
        assertFalse(ability.definition().eventRule().matches(session, demagogue, ability,
            new GameEvent.PlayerExecuted(ExecutionRecord.successful(session.round(), 0, nominee.id(),
                new RoleSnapshot(role.id(), role.team(), role.archetype()), 1L, nomination))));
    }

    @Test
    void nominationMadeByDeadDemagogueCanCount() {
        var session = ExpandedRoleTestSupport.session("demagogue", "monk", "soldier", "spy", "imp");
        var demagogue = session.players().getFirst();
        var nominee = session.players().get(1);
        demagogue.markDead();
        long nomination = nominate(session, demagogue, nominee);

        triggerExecution(session, nominee, nomination);

        assertEquals(1, progress(demagogue).count());
    }

    private static DemagogueProgress progress(GamePlayer demagogue) {
        return demagogue.role().memory().getOrDefault(CoreMemoryKeys.DEMAGOGUE_PROGRESS, DemagogueProgress.empty());
    }

    private static long nominate(GameSession session, GamePlayer nominator, GamePlayer nominee) {
        long nominationId = session.ledger().nominations().size() + 1L;
        session.ledger().nomination(new NominationRecord(session.round(), 0,
            nominator.id(), nominee.id(), nominationId));
        return nominationId;
    }

    private static void triggerExecution(GameSession session, GamePlayer executed, long nominationId) {
        var demagogue = session.players().getFirst();
        var definition = executed.role().definition();
        var snapshot = new RoleSnapshot(definition.id(), definition.team(), definition.archetype());
        var result = session.executeTriggered(new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(demagogue.id(),
            ExpandedRoleTestSupport.ability(demagogue, "demagogue_execution_qualify").instanceId(),
            new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget()),
            new GameEvent.PlayerExecuted(ExecutionRecord.successful(session.round(), 0,
                executed.id(), snapshot, 1L, nominationId)));
        if (!result.effects().roleMemoryEffects().isEmpty()) {
            demagogue.role().memory().set(CoreMemoryKeys.DEMAGOGUE_PROGRESS,
                (DemagogueProgress) ((net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect.Set<?>)
                    result.effects().roleMemoryEffects().getFirst()).value());
        }
    }
}
