package net.methanium.veiled.game.role.transition;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.KnowledgeGrant;

import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteLockContext;

import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.*;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.meeting.*;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;

class FarmerSnitchZealotTest {
    @Test
    void farmerOnlyTriggersAtNightAndSuccessorHasFreshStateAndCanPassAgain() {
        var session = session("farmer", "monk", "chef", "imp", "poisoner");
        var farmer = session.players().getFirst();
        var ability = ability(farmer, "farmer_succession");
        var dayDeath = new GameEvent.PlayerDied(new DeathRecord(farmer.id(), DeathCause.EXECUTION, 1, MatchPhase.MEETING, List.of()));
        assertFalse(ability.definition().eventRule().matches(session, farmer, ability, dayDeath));
        session.players().get(2).markDead();
        farmer.markDead();
        var nightDeath = new GameEvent.PlayerDied(new DeathRecord(farmer.id(), DeathCause.NIGHT_KILL, 1, MatchPhase.NIGHT_RESOLUTION, List.of()));
        assertTrue(ability.definition().eventRule().matches(session, farmer, ability, nightDeath));
        session.players().get(1).role().memory().set(CoreMemoryKeys.VIRGIN_USED, true);
        var result = trigger(session, 0, "farmer_succession", nightDeath);
        assertEquals(session.players().get(1).id(), result.effects().transformations().getFirst().target());
        session.effects().apply(List.of(result), DeathCause.ABILITY);
        var successor = session.players().get(1);
        assertEquals("farmer", successor.role().definition().id());
        assertTrue(successor.role().memory().get(CoreMemoryKeys.VIRGIN_USED).isEmpty());
        assertTrue(ability(successor, "farmer_succession").hasUses());
        assertFalse(ability.hasUses());
        assertTrue(trigger(session, 0, "farmer_succession", nightDeath).effects().transformations().isEmpty());
        session.life().revive(session.players().get(2).id());
        successor.markDead();
        var successorDeath = new GameEvent.PlayerDied(new DeathRecord(successor.id(), DeathCause.NIGHT_KILL, 2, MatchPhase.NIGHT_RESOLUTION, List.of()));
        var next = trigger(session, 1, "farmer_succession", successorDeath);
        assertEquals(session.players().get(2).id(), next.effects().transformations().getFirst().target());
    }

    @Test
    void farmerHasNoSuccessorWithoutLivingActualGoodPlayer() {
        var session = session("farmer", "imp", "poisoner", "assassin", "baron");
        var owner = session.players().getFirst();
        owner.markDead();
        assertTrue(trigger(session, 0, "farmer_succession", new GameEvent.PlayerDied(new DeathRecord(owner.id(),
            DeathCause.NIGHT_KILL, 0, MatchPhase.NIGHT_RESOLUTION, List.of()))).effects().transformations().isEmpty());
    }

    @Test
    void snitchGrantsIndependentDistinctAbsentPoolClaimsToStartingAccomplicesOnly() {
        var session = session("snitch", "poisoner", "assassin", "monk", "imp");
        session.roles().transform(session.players().get(3).id(), RoleRegistry.get("baron"));
        var result = resolve(session, 0, "snitch_safe_claims", new AbilityTarget.NoTarget());
        var claims = result.effects().knowledgeGrants().stream().filter(grant -> grant.entry().source().equals("snitch_safe_claims")).toList();
        assertEquals(Set.of(session.players().get(1).id(), session.players().get(2).id()), claims.stream()
            .map(KnowledgeGrant::recipient).collect(java.util.stream.Collectors.toSet()));
        for (var grant : claims) {
            var ids = grant.entry().value().roleIds();
            assertEquals(3, Set.copyOf(ids).size());
            assertTrue(ids.stream().allMatch(id -> session.possibleRoleIds().contains(id) && !session.roster().containsRole(id)
                && session.content().role(id).team() == Team.GOOD));
        }
        Set<String> seen = new java.util.HashSet<>();
        boolean overlap = false;
        for (int sample = 0; sample < 100; sample++) {
            ability(session.players().getFirst(), "snitch_safe_claims").resetUses();
            var grants = resolve(session, 0, "snitch_safe_claims", new AbilityTarget.NoTarget()).effects().knowledgeGrants().stream()
                .filter(grant -> grant.entry().source().equals("snitch_safe_claims")).toList();
            seen.addAll(grants.getFirst().entry().value().roleIds());
            overlap |= grants.getFirst().entry().value().roleIds().stream().anyMatch(grants.getLast().entry().value().roleIds()::contains);
        }
        assertTrue(overlap);
        assertTrue(seen.size() > 3);
    }

    @Test
    void snitchPreflightRequiresThreeAbsentGoodRolesInConfiguredPool() {
        var session = session("snitch", "poisoner", "imp", "monk", "chef");
        Set<String> tooSmall = Set.of("snitch", "poisoner", "imp", "monk", "chef", "soldier", "slayer");
        var configuration = new RosterConfiguration(session.roster().actualCounts(), tooSmall);
        assertTrue(RosterPreflight.validate(configuration, session.roster(), session.content()).stream()
            .anyMatch(error -> error.contains("Snitch claims")));
        Set<String> enough = new java.util.HashSet<>(tooSmall);
        enough.add("steward");
        assertTrue(RosterPreflight.validate(configuration.withPossibleRoleIds(enough), session.roster(), session.content()).isEmpty());
    }

    @Test
    void snitchPreflightReservesDrunkApparentRoleBeforeSafeClaims() {
        var session = session("snitch", "drunk", "poisoner", "imp");
        Set<String> pool = Set.of("snitch", "drunk", "poisoner", "imp", "soldier", "slayer", "steward");
        var configuration = new RosterConfiguration(session.roster().actualCounts(), pool);
        assertTrue(RosterPreflight.validate(configuration, session.roster(), session.content()).stream()
            .anyMatch(error -> error.contains("Snitch claims")));
        var enough = new java.util.HashSet<>(pool);
        enough.add("monk");
        assertTrue(RosterPreflight.validate(configuration.withPossibleRoleIds(enough), session.roster(), session.content()).isEmpty());
    }

    @Test
    void zealotThresholdAndOwnerLifeAreSnapshottedAtVoteLock() {
        var session = session("zealot", "monk", "chef", "imp", "poisoner");
        var zealot = session.players().getFirst();
        var binding = zealot.role().definition().voteModifiers().getFirst();
        assertTrue(binding.active(session, zealot));
        var atFive = binding.modifier().snapshot(new VoteLockContext(session, zealot));
        zealot.markDead();
        assertFalse(binding.active(session, zealot));
        assertEquals(EffectiveVoteState.YES, atFive.modify(EffectiveVoteState.NO, null));
        var atFour = binding.modifier().snapshot(new VoteLockContext(session, zealot));
        assertEquals(EffectiveVoteState.NO, atFour.modify(EffectiveVoteState.NO, null));
    }
}
