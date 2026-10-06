package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.core.CoreMemoryKeys;
import net.methanium.veiled.game.event.GameEvent;

class ProsecutorTest {
    @Test
    void nominationOfLearnedTargetQualifies() {
        var session = ExpandedRoleTestSupport.session("prosecutor", "monk", "soldier", "spy", "imp");
        var prosecutor = session.players().getFirst();
        var target = session.players().get(1);
        session.memory().set(CoreMemoryKeys.PROSECUTOR_TARGET, target.id());

        var result = triggerNomination(session, prosecutor, target);

        assertTrue(result.successful());
        assertEquals(1, result.effects().executionWins().size());
        assertEquals(target.id(), result.effects().executionWins().getFirst().executionTarget());
    }

    @Test
    void nominationOfOtherPlayersDoesNotQualify() {
        var session = ExpandedRoleTestSupport.session("prosecutor", "monk", "soldier", "spy", "imp");
        var prosecutor = session.players().getFirst();
        var learned = session.players().get(1);
        var other = session.players().get(2);
        session.memory().set(CoreMemoryKeys.PROSECUTOR_TARGET, learned.id());

        assertFalse(available(session, prosecutor, prosecutor, other));
    }

    @Test
    void nominationsByOtherPlayersDoNotQualify() {
        var session = ExpandedRoleTestSupport.session("prosecutor", "monk", "soldier", "spy", "imp");
        var prosecutor = session.players().getFirst();
        var target = session.players().get(1);
        var nominator = session.players().get(2);
        session.memory().set(CoreMemoryKeys.PROSECUTOR_TARGET, target.id());

        assertFalse(available(session, prosecutor, nominator, target));
    }

    @Test
    void bindingRequiresLivingProsecutor() {
        var session = ExpandedRoleTestSupport.session("prosecutor", "monk", "soldier", "spy", "imp");
        var prosecutor = session.players().getFirst();
        var target = session.players().get(1);
        session.memory().set(CoreMemoryKeys.PROSECUTOR_TARGET, target.id());
        prosecutor.markDead();

        var result = triggerNomination(session, prosecutor, target);

        assertTrue(result.effects().executionWins().isEmpty());
    }

    private static net.methanium.veiled.game.action.AbilityResolution triggerNomination(
            GameSession session, net.methanium.veiled.game.player.GamePlayer nominator,
            net.methanium.veiled.game.player.GamePlayer nominee) {
        var prosecutor = session.players().getFirst();
        return session.executeTriggered(new net.methanium.veiled.game.ability.AbilityIntent(prosecutor.id(),
            ExpandedRoleTestSupport.ability(prosecutor, "prosecutor_bind_nomination").instanceId(),
            new AbilityTarget.NoTarget()),
            new GameEvent.PlayerNominated(nominator.id(), nominee.id(), session.round(), 1L));
    }

    private static boolean available(GameSession session,
            net.methanium.veiled.game.player.GamePlayer prosecutor,
            net.methanium.veiled.game.player.GamePlayer nominator,
            net.methanium.veiled.game.player.GamePlayer nominee) {
        var ability = ExpandedRoleTestSupport.ability(prosecutor, "prosecutor_bind_nomination");
        return ability.definition().eventRule().matches(session, prosecutor, ability,
            new GameEvent.PlayerNominated(nominator.id(), nominee.id(), session.round(), 1L));
    }
}
