package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import net.methanium.veiled.game.history.*;
import net.methanium.veiled.game.information.*;
import net.methanium.veiled.game.information.registration.*;
import net.methanium.veiled.game.role.*;
import net.methanium.veiled.journal.*;
import org.junit.jupiter.api.Test;

class NarrativeRepresentationBoundaryTest {
    @Test
    void dossierDoesNotExposeEngineRepresentation() {
        var session = TestSessionFactory.createConfiguredRoles("drunk", "chef", "recluse", "imp", "mayor");
        var ids = session.playersBySeat().stream().map(player -> player.id()).toList();
        var ledger = session.ledger();
        for (int index = 0; index < ids.size(); index++) {
            var role = session.player(ids.get(index)).role().definition();
            var actual = new RoleSnapshot(role.id(), role.team(), role.archetype());
            ledger.initialPlayer(new PlayerInitialState(ids.get(index), "Player" + index, index, actual,
                index == 0 ? new RoleSnapshot("chef", Team.GOOD, RoleArchetype.VILLAGER) : actual));
        }
        var actual = new RegistrationIdentity("recluse", Team.GOOD, RoleArchetype.BURDENER);
        var registered = new RegistrationIdentity("imp", Team.BAD, RoleArchetype.INSTIGATOR);
        ledger.observation(new Observation(ObservationType.COUNT_RESULT, ids.get(0), new InformationSubject.None(),
            InformationValue.integer(1), InformationValue.integer(2), InformationRecipientPolicy.ALIVE_ONLY,
            1, MatchPhase.NIGHT_RESOLUTION, "chef_info", true,
            new InformationProvenance(List.of(new RegistrationResolution(ids.get(2), actual, registered, "recluse")),
                Set.of(InformationUnreliabilityCause.DUD_ABILITY, InformationUnreliabilityCause.POISONED))));
        ledger.knowledgeGrant(new FactContext(0, MatchPhase.STARTING, 0), new KnowledgeGrantRecord(ids.get(3),
            "instigator_safe_claims", new KnowledgeEntry(ObservationType.ROLE_ABSENT, null,
                InformationValue.roles(List.of("undertaker")), "instigator_safe_claims")));
        ledger.abilityDecision(new FactContext(1, MatchPhase.NIGHT_SELECTION, 2), new AbilityDecisionRecord(ids.get(0),
            java.util.UUID.randomUUID(), "internal_unused_ability", AbilityDecisionRecord.DecisionKind.PASSED, null));
        ledger.death(new net.methanium.veiled.game.death.DeathRecord(ids.get(1), DeathCause.NIGHT_KILL, 1,
            MatchPhase.NIGHT_RESOLUTION, List.of()));
        ledger.outcome(new FactContext(1, MatchPhase.GAME_END, 3), new MatchOutcomeRecord(
            new GameOutcome(Team.BAD, "standard_bad_final_three", "win.veiled.bad.final_three"), ledger.latestFactId(),
            ids.stream().map(id -> {
                var role = session.player(id).role().definition();
                return new PlayerFinalState(id, !id.equals(ids.get(1)), new RoleSnapshot(role.id(), role.team(), role.archetype()));
            }).toList()));
        var dossier = new NarrativeDossierBuilder(session, ledger).build();
        String rendered = new NarrativeDossierRenderer().render(session);
        assertFalse(rendered.contains("[["));
        assertFalse(Pattern.compile("\\b(?:ability|role|term|status|win|team|archetype)\\.veiled\\.").matcher(rendered).find());
        for (String forbidden : List.of("DUD_ABILITY", "POISONED]", "standard_bad_final_three", "NIGHT_RESOLUTION", "NIGHT_KILL",
                "chef_info", "instigator_safe_claims", "internal_unused_ability", "OUTCOME_BOUNDARY"))
            assertFalse(rendered.contains(forbidden), forbidden);
        assertTrue(rendered.contains("registered as"));
        assertTrue(rendered.contains("apparent Chef starting information"));
        assertTrue(rendered.contains("Undistorted result: 1 neighbouring pair"));
        assertTrue(rendered.contains("Dud Ability"));
        assertTrue(rendered.contains("living Instigator"));
        assertEquals(2, dossier.information().size());
        assertTrue(dossier.facts().size() < ledger.timeline().size());
    }
}
