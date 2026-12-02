package net.methanium.veiled.game.role.attack;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static net.methanium.veiled.game.role.attack.HydraTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleScores;

class HydraPublicHistoryTest {
    @Test
    void hydraUsesExistingTwoSafeClaimsAndUnscoredRoleDefinition() {
        var session = hydraSession("hydra", "baron", "chef", "slayer", "soldier");
        var role = session.players().getFirst().role().definition();
        assertEquals(RoleArchetype.INSTIGATOR, role.archetype());
        assertEquals(RoleScores.UNSCORED, role.scores());
        assertEquals(2, CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT);
        session.absentGoodRoles().initialize();
        var result = ExpandedRoleTestSupport.trigger(session, 0, "instigator_safe_claims", new net.methanium.veiled.game.mechanics.event.GameEvent.GameStarted());
        session.applyAbilityResolutions(List.of(result));
        var claims = session.players().getFirst().knowledge().entries().getLast().value().roleIds();
        assertEquals(2, claims.size());
        assertEquals(2, Set.copyOf(claims).size());
        for (String claim : claims) {
            assertEquals(RoleArchetype.VILLAGER, session.content().role(claim).archetype());
            assertFalse(session.roster().containsRole(claim));
        }
    }

    @Test
    void publiclyPossibleHydraExplainsOneOrTwoDeathsWithoutConsensusInputs() {
        for (int count : List.of(1, 2)) {
            var base = hydraSession("coroner", "hydra", "chef", "slayer", "soldier", "poisoner");
            var session = TestSessionFactory.create(base.matchId(), base.config(),
                base.rosterConfiguration().withPossibleRoleIds(Set.of("coroner", "hydra", "chef", "slayer", "soldier", "poisoner", "monk", "empath")),
                base.playersBySeat().stream().map(player -> player.id()).toList(), base.map(), base.roster());
            for (var player : session.players()) ExpandedRoleTestSupport.assign(session, player,
                base.player(player.id()).role().definition());
            SessionTestAccess.beginLaterNight(session, 0);
            assertTrue(session.collectiveNightActions().lockedHydra().isEmpty());
            for (int index = 2; index < 2 + count; index++) {
                session.players().get(index).markDead();
                session.ledger().death(new DeathRecord(session.players().get(index).id(), DeathCause.NIGHT_KILL,
                    session.round(), MatchPhase.NIGHT_RESOLUTION, List.of()));
            }
            var result = ExpandedRoleTestSupport.resolve(session, 0, "coroner_info", new AbilityTarget.NoTarget());
            var request = result.effects().observations().getFirst();
            assertTrue(request.domain().validatedCandidates(session, request).contains(InformationValue.yesNo(false)));
        }
    }

    @Test
    void chambermaidPublicDomainIncludesHydraAndAccompliceCollectiveChoices() {
        var base = hydraSession("chambermaid", "hydra", "scarlet_woman", "chef", "soldier", "mayor");
        var session = TestSessionFactory.create(base.matchId(), base.config(),
            base.rosterConfiguration().withPossibleRoleIds(Set.of("chambermaid", "hydra", "scarlet_woman", "chef",
                "soldier", "mayor", "washerwoman", "librarian")),
            base.playersBySeat().stream().map(player -> player.id()).toList(), base.map(), base.roster());
        for (var player : session.players()) {
            ExpandedRoleTestSupport.assign(session, player, base.player(player.id()).role().definition());
            player.role().definition().setupHook().initialSetup(session, player, player.role());
        }
        SessionTestAccess.beginLaterNight(session, 0);
        choose(session, 1, 3);
        choose(session, 2, 4);
        session.forceCloseNightSelection();
        var result = ExpandedRoleTestSupport.resolve(session, 0, "chambermaid_info", ExpandedRoleTestSupport.pair(session, 1, 2));
        var request = result.effects().observations().getFirst();
        assertEquals(InformationValue.integer(2), request.mechanicalValue());
        assertTrue(request.domain().validatedCandidates(session, request).contains(InformationValue.integer(2)));
    }
}
