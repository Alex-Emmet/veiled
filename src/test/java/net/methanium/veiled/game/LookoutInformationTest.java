package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.information.InformationDomains;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationSubject;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.role.Team;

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
}
