package net.methanium.veiled.game.role.attack;

import net.methanium.veiled.game.session.error.GameRuleException;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.server.runtime.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.EffectResolver;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.history.meeting.NominationRecord;

class HeadsmanTest {
    @Test
    void nominatedSoldierDiesButPreviousRoundNominationDoesNotBypassImmunity() {
        for (int nominatedRound : List.of(0, 1)) {
            var session = TestSessionFactory.createConfiguredRoles("headsman", "soldier", "monk", "poisoner");
            for (var player : session.players()) ExpandedRoleTestSupport.assign(session, player, player.role().definition());
            SessionTestAccess.beginLaterNight(session, 0);
            var actor = session.players().getFirst();
            var target = session.players().get(1);
            session.ledger().nomination(new NominationRecord(nominatedRound, 0, actor.id(), target.id(), 1));
            var ability = ExpandedRoleTestSupport.ability(actor, "headsman_kill");
            var result = new AbilityExecutor(session).execute(new AbilityIntent(actor.id(), ability.instanceId(),
                new AbilityTarget.PlayerTarget(target.id())), null);
            assertTrue(result.successful());
            var attack = result.effects().lethalAttempts().getFirst();
            assertEquals(nominatedRound == 1 ? LethalPolicy.UNSTOPPABLE : LethalPolicy.NORMAL, attack.policy());
            assertEquals(AttackKind.DEMON_NIGHT_KILL, attack.attackKind());
            new EffectResolver(session).apply(List.of(result), DeathCause.NIGHT_KILL);
            assertEquals(nominatedRound != 1, target.alive());
            var death = session.ledger().latestDeath(target.id());
            assertEquals(nominatedRound == 1, death.isPresent());
            death.ifPresent(record -> {
                assertEquals(actor.id(), record.sources().getFirst().actor());
                assertEquals("headsman_kill", record.sources().getFirst().abilityId());
            });
        }
    }

    @Test
    void headsmanCannotSelectOnFirstNightAndRetainsSafeClaims() {
        var session = TestSessionFactory.createConfiguredRoles("headsman", "soldier", "monk", "poisoner");
        for (var player : session.players()) ExpandedRoleTestSupport.assign(session, player, player.role().definition());
        SessionTestAccess.beginInitialNight(session, 0);
        var actor = session.players().getFirst();
        assertTrue(actor.role().definition().abilityIds().contains("instigator_safe_claims"));
        var ability = ExpandedRoleTestSupport.ability(actor, "headsman_kill");
        assertThrows(net.methanium.veiled.game.session.error.GameRuleException.class, () -> session.actions().select(actor.id(),
            ability.instanceId(), new AbilityTarget.PlayerTarget(session.players().get(1).id())));
    }
}
