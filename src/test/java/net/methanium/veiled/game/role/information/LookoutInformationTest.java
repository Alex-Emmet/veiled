package net.methanium.veiled.game.role.information;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.methanium.veiled.game.knowledge.information.publicmodel.CandidateRoles;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicWorldQuery;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomains;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.content.role.definition.Team;

class LookoutInformationTest {
    @Test
    void roleListDomainHasOnlyDistinctMixedTeamTriplesAndContainsTruth() {
        var session = TestSessionFactory.createConfiguredRoles("lookout", "monk", "imp", "saint", "poisoner");
        var target = session.players().stream().filter(player -> player.role().definition().id().equals("monk"))
            .findFirst().orElseThrow();
        List<String> truth = List.of("monk", "washerwoman", "imp");
        var request = ObservationRequest.modifiable(session.players().getFirst().id(),
            InformationSubject.player(target.id()), ObservationType.CUSTOM, InformationValue.roles(truth),
            InformationRecipientPolicy.ALIVE_OR_DEAD, InformationDomains.lookoutTriples());

        var candidates = InformationDomains.lookoutTriples().validatedCandidates(session, request);

        assertTrue(candidates.contains(InformationValue.roles(truth)));
        assertTrue(candidates.size() > 1);
        for (var candidate : candidates) {
            var ids = candidate.roleIds();
            assertEquals(3, ids.stream().distinct().count());
            assertTrue(ids.stream().map(session.content()::role).anyMatch(role -> role.team() == Team.GOOD));
            assertTrue(ids.stream().map(session.content()::role).anyMatch(role -> role.team() == Team.BAD));
        }
    }
    @Test
    void orderedDomainsMatchOriginalTriplesBeforeAndAfterPublicKnowledgeChanges() {
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.fastConfig().build(), Set.of("goon_burdener"),
            "lookout", "monk", "imp", "saint", "poisoner");
        var observer = session.players().getFirst();
        var target = session.players().get(1);
        var domain = PublicInformationDomains.lookoutTriples(observer.id(), target.id());
        var request = ObservationRequest.modifiable(observer.id(), InformationSubject.of(target.id()),
            ObservationType.CUSTOM, InformationValue.roles(List.of("monk", "goon", "imp")),
            InformationRecipientPolicy.ALIVE_ONLY, domain);

        var legacy = originalTriples(session);
        assertEquals(legacy, InformationDomains.lookoutTriples().candidates(session, request));
        var early = domain.prepare(session, request, null);
        assertEquals(publicTriples(session, request, legacy), early.values());
        assertSame(early, domain.prepare(session, request, early));

        observer.knowledge().add(new KnowledgeEntry(ObservationType.CUSTOM, InformationSubject.none(),
            InformationValue.roles(List.of("poisoner", "slayer")), "instigator_safe_claims", session.round(), session.phase()));
        var late = domain.prepare(session, request, early);
        assertNotSame(early, late);
        assertNotEquals(early.values(), late.values());
        assertEquals(publicTriples(session, request, legacy), late.values());
    }

    private static List<InformationValue> publicTriples(GameSession session, ObservationRequest request,
            List<InformationValue> legacy) {
        var target = request.subject().players().getFirst();
        Set<String> possible = CandidateRoles.ids(session).stream()
            .filter(id -> new PublicWorldQuery(session, request.observer()).role(target, role -> role.id().equals(id)).possible())
            .collect(Collectors.toSet());
        return legacy.stream().filter(value -> value.roleIds().stream().anyMatch(possible::contains)).toList();
    }

    private static List<InformationValue> originalTriples(GameSession session) {
        var ids = CandidateRoles.ids(session);
        var values = new ArrayList<InformationValue>();
        for (int first = 0; first < ids.size(); first++) {
            for (int second = first + 1; second < ids.size(); second++) {
                for (int third = second + 1; third < ids.size(); third++) {
                    String a = ids.get(first);
                    String b = ids.get(second);
                    String c = ids.get(third);
                    var teams = List.of(a, b, c).stream().map(id -> session.content().role(id).team()).toList();
                    if (!teams.contains(Team.GOOD) || !teams.contains(Team.BAD)) continue;
                    values.add(InformationValue.roles(List.of(a, b, c)));
                    values.add(InformationValue.roles(List.of(a, c, b)));
                    values.add(InformationValue.roles(List.of(b, a, c)));
                    values.add(InformationValue.roles(List.of(b, c, a)));
                    values.add(InformationValue.roles(List.of(c, a, b)));
                    values.add(InformationValue.roles(List.of(c, b, a)));
                }
            }
        }
        return values;
    }

}
