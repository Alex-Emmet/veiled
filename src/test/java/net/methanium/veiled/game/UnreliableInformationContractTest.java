package net.methanium.veiled.game;

import static net.methanium.veiled.game.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.action.*;
import net.methanium.veiled.game.core.CoreMemoryKeys;
import net.methanium.veiled.game.death.*;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.history.ExecutionRecord;
import net.methanium.veiled.game.information.*;
import net.methanium.veiled.game.role.*;

class UnreliableInformationContractTest {
    @Test
    void everyUnreliableAbilityDeliversADomainMemberWithoutChangingObservationMetadata() {
        net.methanium.veiled.game.core.CoreContent.initialize();
        var covered = new HashSet<String>();
        for (var role : RoleRegistry.all()) {
            for (String id : role.abilityIds()) {
                if (AbilityRegistry.get(id).dysfunctionPolicy() != DysfunctionPolicy.UNRELIABLE_INFORMATION) continue;
                covered.add(id);
                for (var mode : AbilityExecutionMode.values()) {
                    var session = session(role.id(), "monk", "soldier", "butler", "poisoner", "imp");
                    session.advanceRound();
                    if (!id.equals("juggler_guesses")) session.advanceRound();
                    else session.beginFreeDayForTesting(0);
                    var actor = session.players().getFirst();
                    var ability = ability(actor, id);
                    ability.setExecutionMode(mode);
                    actor.role().memory().set(CoreMemoryKeys.JUGGLER_GUESSES,
                        List.of(new PlayerRoleGuess(session.players().get(1).id(), "monk")));
                    session.ledger().execution(ExecutionRecord.successful(session.round(), 100,
                        session.players().get(2).id(), null, 17L, 10L));
                    AbilityTarget target = switch (id) {
                        case "fortune_teller_info", "seamstress_info", "chambermaid_info" -> pair(session, 1, 2);
                        case "dreamer_info", "lookout_info", "nightwatchman_info", "ravenkeeper_info" -> target(session, 1);
                        case "juggler_guesses" -> new AbilityTarget.GuessListTarget(List.of(
                            new PlayerRoleGuess(session.players().get(1).id(), "monk")));
                        default -> new AbilityTarget.NoTarget();
                    };
                    GameEvent event = null;
                    if (id.equals("ravenkeeper_info") || id.equals("sage_info")) {
                        actor.markDead();
                        event = new GameEvent.PlayerDied(new DeathRecord(actor.id(), DeathCause.NIGHT_KILL,
                            session.round(), MatchPhase.NIGHT_RESOLUTION, List.of(new DeathSource(
                                session.players().getLast().id(), "imp_kill", AttackKind.DEMON_NIGHT_KILL,
                                Team.BAD, RoleArchetype.INSTIGATOR))));
                    }
                    var result = new AbilityExecutor(session).execute(new AbilityIntent(actor.id(), ability.instanceId(), target), event);
                    assertTrue(result.successful(), id);
                    assertEquals(id.equals("juggler_guesses") ? 0 : 1, result.effects().observations().size(), id);
                    for (var request : result.effects().observations()) {
                        assertValidInformationDomain(session, request);
                        var recipient = session.player(request.observer());
                        int before = recipient.knowledge().entries().size();
                        session.information().resolve(request.forcedUnreliable(), DeliveryTiming.IMMEDIATE, id);
                        assertEquals(before + 1, recipient.knowledge().entries().size(), id);
                        var delivered = recipient.knowledge().entries().getLast();
                        assertTrue(request.domain().validatedCandidates(session, request).contains(delivered.value()), id);
                        assertEquals(request.type(), delivered.type());
                        assertEquals(request.subject(), delivered.subject());
                        assertEquals(id, delivered.source());
                        assertEquals(session.round(), delivered.round());
                        assertEquals(session.phase(), delivered.phase());
                        assertSingletonMayBeUnreliable(session, request);
                    }
                }
            }
        }
        var expected = AbilityRegistry.all().stream().filter(ability -> ability.dysfunctionPolicy() == DysfunctionPolicy.UNRELIABLE_INFORMATION)
            .map(AbilityDefinition::id).collect(java.util.stream.Collectors.toSet());
        assertEquals(expected, covered);
    }

    private static void assertValidInformationDomain(GameSession session, ObservationRequest request) {
        var values = request.domain().validatedCandidates(session, request);
        assertFalse(values.isEmpty());
        assertTrue(values.contains(request.mechanicalValue()));
        assertTrue(values.stream().allMatch(value -> value.type() == request.mechanicalValue().type()));
    }

    private static void assertSingletonMayBeUnreliable(GameSession session, ObservationRequest request) {
        var singleton = ObservationRequest.modifiable(request.observer(), request.subject(), request.type(),
            request.mechanicalValue(), request.recipientPolicy(), InformationDomains.values(List.of(request.mechanicalValue())));
        assertEquals(List.of(request.mechanicalValue()), singleton.domain().validatedUnreliableCandidates(session, singleton));
        var recipient = session.player(request.observer());
        int before = recipient.knowledge().entries().size();
        session.information().resolve(singleton.forcedUnreliable(), DeliveryTiming.IMMEDIATE, "test_info");
        assertEquals(before + 1, recipient.knowledge().entries().size());
        assertEquals(request.mechanicalValue(), recipient.knowledge().entries().getLast().value());
    }
}
