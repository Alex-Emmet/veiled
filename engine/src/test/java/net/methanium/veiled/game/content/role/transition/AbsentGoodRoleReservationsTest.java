package net.methanium.veiled.game.content.role.transition;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.participant.admin.TeamPolicy;
import net.methanium.veiled.game.session.random.RandomDomain;
import org.junit.jupiter.api.Test;

class AbsentGoodRoleReservationsTest {
    @Test void startupPlansPrimaryClaimsAndApparentIdentitiesTogether() {
        var session = ExpandedRoleTestSupport.session("imp", "lunatic", "drunk", "monk", "poisoner");
        var reservations = session.absentGoodRoles();
        reservations.initialize();
        var instigator = AbsentGoodRoleReservations.startingPrimary(session.players().get(0).id());
        var lunatic = AbsentGoodRoleReservations.startingPrimary(session.players().get(1).id());
        String appearance = reservations.startingAppearance(session.players().get(2).id()).id();
        var first = reservations.requireBundle(instigator).roleIds();
        var second = reservations.requireBundle(lunatic).roleIds();
        assertEquals(2, first.size());
        assertEquals(2, second.size());
        assertTrue(Collections.disjoint(first, second));
        var reserved = new HashSet<>(first);
        reserved.addAll(second);
        assertTrue(reserved.add(appearance));
        assertTrue(reserved.stream().noneMatch(session.roster()::containsRole));

        var owner = session.players().getFirst();
        owner.markDead();
        session.roles().transform(owner.id(), session.content().role("chef"));
        assertEquals(first, reservations.requireBundle(instigator).roleIds());
    }

    @Test void tooFewLegalAppearancesFailEvenWhenPrimaryClaimsFit() {
        var session = ExpandedRoleTestSupport.session("imp", "lunatic", "drunk", "mummer");
        var roster = session.roster();
        var pool = Set.of("imp", "lunatic", "drunk", "mummer", "soldier", "chef", "clockmaker", "bellkeeper", "undertaker", "fortune_teller");
        var configuration = session.rosterConfiguration().withPossibleRoleIds(pool);
        assertFalse(AbsentGoodRoleReservations.feasible(configuration, roster, session.content()));
    }

    @Test void snitchBundlesCanOverlapAndAreReadIdempotently() {
        var base = ExpandedRoleTestSupport.session("snitch", "poisoner", "assassin", "imp", "monk");
        var config = base.rosterConfiguration().withPossibleRoleIds(
            Set.of("snitch", "poisoner", "assassin", "imp", "monk", "soldier", "chef", "slayer"));
        var session = net.methanium.veiled.game.fixtures.TestSessionFactory.create(base.matchId(), base.config(), config,
            base.players().stream().map(net.methanium.veiled.game.participant.player.GamePlayer::id).toList(), base.map(), base.roster());
        for (var player : session.players()) ExpandedRoleTestSupport.assign(session, player, base.player(player.id()).role().definition());
        session.absentGoodRoles().initialize();
        var bundles = session.players().stream().skip(1).limit(2).map(player -> session.absentGoodRoles()
            .requireBundle(AbsentGoodRoleReservations.startingSnitch(player.id()))).toList();
        assertEquals(Set.of("soldier", "chef", "slayer"), Set.copyOf(bundles.getFirst().roleIds()));
        assertEquals(Set.copyOf(bundles.getFirst().roleIds()), Set.copyOf(bundles.getLast().roleIds()));
        assertSame(bundles.getFirst(), session.absentGoodRoles().requireBundle(bundles.getFirst().entitlement()));
    }

    @Test void acquisitionPreviewIsDetachedAndACompetingPlanInvalidatesIt() {
        var session = ExpandedRoleTestSupport.session("monk", "chef", "imp", "saint");
        var baseline = ExpandedRoleTestSupport.session("monk", "chef", "imp", "saint");
        var service = session.roleAcquisitions();
        var owner = session.players().getFirst();
        var other = session.players().get(1);
        var lunatic = session.content().role("lunatic");
        var first = service.prepare(owner.id(), lunatic, TeamPolicy.ROLE_DEFAULT);
        var retry = service.prepare(owner.id(), lunatic, TeamPolicy.ROLE_DEFAULT);
        assertEquals(first.reservations(), retry.reservations());
        assertEquals(baseline.random(RandomDomain.ABSENT_ROLE_ALLOCATION).nextLong(),
            session.random(RandomDomain.ABSENT_ROLE_ALLOCATION).nextLong());

        var competing = service.prepare(other.id(), lunatic, TeamPolicy.ROLE_DEFAULT);
        service.commit(competing);
        assertFalse(service.current(first));
        assertThrows(IllegalStateException.class, () -> service.commit(first));

        service.deliverInformation(competing);
        service.deliverInformation(competing);
        var claimEntries = other.knowledge().entries().stream().filter(entry -> entry.source().equals("instigator_safe_claims")).toList();
        assertEquals(1, claimEntries.size());
        assertEquals(List.copyOf(competing.reservations().bundles().values()).getFirst().roleIds(),
            claimEntries.getFirst().value().roleIds());
    }
}
