package net.methanium.veiled.game.information;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import static org.junit.jupiter.api.Assertions.*;

import java.math.BigInteger;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.content.core.roles.state.HarbingerCommitments.HarbingerMark;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.fixtures.EngineTestHost;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.SystemProperties;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomain;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomains;
import net.methanium.veiled.game.knowledge.information.domain.NobleInputs;
import net.methanium.veiled.game.knowledge.information.domain.PreparedInformationDomain;
import net.methanium.veiled.game.knowledge.information.domain.PublicBooleanDomains;
import net.methanium.veiled.game.knowledge.information.domain.PublicInformationDomains;
import net.methanium.veiled.game.knowledge.information.domain.RegistrationCountDomains;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicWorldQuery;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.presentation.PublicDeclaration;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.PublicResolutionProgress;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;

class ProductionDomainBudgetTest {
    @Test
    void nobleYieldsPreservesTruthOrderAndReusesEqualInputs() {
        var session = TestSessionFactory.createConfiguredRoles("noble", "monk", "chef", "imp", "poisoner");
        var control = TestSessionFactory.createConfiguredRoles("noble", "monk", "chef", "imp", "poisoner");
        var observer = session.players().getFirst().id();
        var selected = List.of(session.players().get(3).id(), session.players().get(1).id(), session.players().get(2).id());
        var truth = InformationValue.players(selected);
        var domain = PublicInformationDomains.noble(observer);
        var request = request(observer, truth, domain);

        var work = domain.beginPreparation(session, request, null);
        assertFalse(work.advance(new ResolutionWorkBudget(0)));
        assertFalse(work.advance(new ResolutionWorkBudget(1)));
        var sliced = finishInSlices(work);
        var synchronous = domain.prepare(session, request, null);
        assertEquals(synchronous.values(), sliced.values());
        assertEquals(legacyNoble(session, observer, request), sliced.values());
        assertTrue(sliced.values().contains(truth));
        assertEquals(1, sliced.values().stream()
            .filter(value -> Set.copyOf(value.players()).equals(Set.copyOf(selected))).count());
        assertSame(sliced, domain.prepare(session, request.withPreparedDomain(sliced), sliced));
        assertEquals(control.random().nextLong(), session.random().nextLong());
    }

    @Test
    void sentinelCandidateEnumerationAndValidationYieldIndependently() {
        var session = TestSessionFactory.createConfiguredRoles("sentinel", "monk", "chef", "imp", "poisoner");
        var seats = session.playersBySeat();
        var truth = InformationValue.players(List.of(seats.get(3).id(), seats.get(1).id()));
        var domain = InformationDomains.playerList(2, player -> true);
        var request = request(seats.getFirst().id(), truth, domain);

        var work = domain.beginPreparation(session, request, null);
        assertFalse(work.advance(new ResolutionWorkBudget(0)));
        assertFalse(work.advance(new ResolutionWorkBudget(10)));
        assertFalse(work.advance(new ResolutionWorkBudget(0)));
        var prepared = finishInSlices(work);
        assertEquals(10, prepared.values().size());
        assertEquals(domain.prepare(session, request, null).values(), prepared.values());
        assertTrue(prepared.values().contains(truth));
    }

    @Test
    void lateRelevantLifeChangeIsNotReused() {
        var session = TestSessionFactory.createConfiguredRoles("noble", "monk", "chef", "imp", "poisoner");
        var observer = session.players().getFirst().id();
        var truth = InformationValue.players(List.of(session.players().get(1).id(), session.players().get(2).id(),
            session.players().get(3).id()));
        var domain = PublicInformationDomains.noble(observer);
        var request = request(observer, truth, domain);
        var early = domain.prepare(session, request, null);

        session.players().get(4).markDead();
        assertNotSame(early, domain.prepare(session, request.withPreparedDomain(early), early));
    }

    @Test
    void productionProvidersMatchAcrossAllowances() {
        var session = TestSessionFactory.createConfiguredRoles("fortune_teller", "monk", "chef", "imp", "poisoner", "saint");
        var observer = session.players().getFirst().id();
        var players = session.playersBySeat().stream().map(player -> player.id()).toList();
        assertSameAcrossAllowances(session, PublicBooleanDomains.fortuneTeller(observer, List.of(players.get(1), players.get(3))),
            request(observer, InformationValue.yesNo(true), null));
        assertSameAcrossAllowances(session, PublicBooleanDomains.sameTeam(observer, players.get(1), players.get(4)),
            request(observer, InformationValue.yesNo(false), null));
        assertSameAcrossAllowances(session, PublicBooleanDomains.nearestEvilDirection(observer),
            request(observer, InformationValue.yesNo(true), null));
        assertSameAcrossAllowances(session, RegistrationCountDomains.evilPlayers(observer, players.subList(1, 5)),
            request(observer, InformationValue.integer(2), null));
        assertSameAcrossAllowances(session, PublicInformationDomains.steward(observer),
            request(observer, InformationValue.player(players.get(1)), null));
        assertSameAcrossAllowances(session, PublicInformationDomains.knight(observer),
            request(observer, InformationValue.players(List.of(players.get(1), players.get(2))), null));
        assertSameAcrossAllowances(session, PublicInformationDomains.candidateRole(observer, RoleArchetype.BURDENER),
            request(observer, InformationValue.candidateNoMatch(), null));
    }

    @Test
    void fortuneTellerRestrictedRosterMatchesLegacyOrder() {
        var session = TestSessionFactory.createConfiguredRoles("fortune_teller", "monk", "imp");
        var observer = session.players().getFirst().id();
        var targets = List.of(session.players().get(1).id(), session.players().get(2).id());
        var domain = PublicBooleanDomains.fortuneTeller(observer, targets);
        var request = request(observer, InformationValue.yesNo(true), domain);
        assertEquals(List.of(InformationValue.yesNo(true)), finishInSlices(domain.beginPreparation(session, request, null)).values());
        assertEquals(domain.prepare(session, request, null).values(), finishInSlices(domain.beginPreparation(session, request, null)).values());
    }

    @Test
    void unreliableDeliveryDrawsTheSameValueAcrossAllowances() {
        assertEquals(deliverUnreliableNoble(Long.MAX_VALUE), deliverUnreliableNoble(1));
    }

    @Test
    void cancellingAnOrdinalReadDoesNotConsumeTheObservationDraw() {
        var session = TestSessionFactory.createConfiguredRoles("noble", "monk", "chef", "imp", "poisoner");
        var observer = session.players().getFirst();
        var reading = forcedOrdinalRead(session, player -> true);
        var work = resolve(session, reading);

        var index = advanceToReservation(session, work, BigInteger.TEN);
        work.cancel();

        try (var retry = session.random().reserveIndex(BigInteger.TEN)) {
            assertEquals(index, retry.index());
        }
        assertTrue(observer.knowledge().entries().isEmpty());
        resolve(session, reading).finish();
        var entry = observer.knowledge().entries().getLast();
        assertEquals(entry.candidates().beginReadOrdinal(index).finish(), entry.value());
    }

    @Test
    void changedDomainDuringAnOrdinalReadRecapturesBeforeCommittingTheDraw() {
        var session = TestSessionFactory.createConfiguredRoles("noble", "monk", "chef", "imp", "poisoner");
        var observer = session.players().getFirst();
        var work = resolve(session, forcedOrdinalRead(session, GamePlayer::alive));

        var index = advanceToReservation(session, work, BigInteger.valueOf(6));
        session.players().getLast().markDead();
        for (int i = 0; i < 1_000 && !work.advance(new ResolutionWorkBudget(1)); i++) {}
        work.completedValue();

        var entry = observer.knowledge().entries().getLast();
        assertEquals(BigInteger.valueOf(6), entry.candidates().candidateCount());
        assertEquals(entry.candidates().beginReadOrdinal(index).finish(), entry.value());
        assertFalse(entry.value().players().contains(session.players().getLast().id()));
        assertEquals(1, observer.knowledge().entries().size());
    }

    private static ObservationRequest forcedOrdinalRead(GameSession session, Predicate<GamePlayer> eligible) {
        var observer = session.players().getFirst();
        var truth = InformationValue.players(session.playersBySeat().subList(1, 3).stream().map(GamePlayer::id).toList());
        return request(observer.id(), truth, InformationDomains.playerList(2, eligible)).forcedUnreliable();
    }

    private static BigInteger advanceToReservation(GameSession session, ExactWork<?> work, BigInteger candidateCount) {
        BigInteger index;
        try (var expected = session.random().reserveIndex(candidateCount)) {
            index = expected.index();
        }

        for (int i = 0; i < 1_000; i++) {
            assertFalse(work.advance(new ResolutionWorkBudget(1)));
            try (var probe = session.random().reserveIndex(BigInteger.ONE)) {
                assertEquals(BigInteger.ZERO, probe.index());
            } catch (IllegalStateException reserved) {
                return index;
            }
        }
        return fail("Observation did not reserve a random index");
    }

    // Returns the delivered value's index in the plausible list and the next match draw.
    private static List<Long> deliverUnreliableNoble(long allowance) {
        var session = TestSessionFactory.createConfiguredRoles("noble", "monk", "chef", "imp", "poisoner");
        var observer = session.players().getFirst();
        var truth = InformationValue.players(List.of(session.players().get(3).id(), session.players().get(1).id(),
            session.players().get(2).id()));
        var domain = PublicInformationDomains.noble(observer.id());
        var work = session.information().beginResolve(request(observer.id(), truth, domain).forcedUnreliable(),
            net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming.IMMEDIATE, "noble_info",
            net.methanium.veiled.game.knowledge.information.delivery.InformationProvenance.empty(), session.round(), null);
        while (!work.advance(new ResolutionWorkBudget(allowance))) {}

        var entry = observer.knowledge().entries().getLast();
        return List.of((long) entry.plausibleValues().indexOf(entry.value()), session.random().nextLong());
    }

    @Test
    void historicalRegistrationKeepsTheEventsLifeAndRoleBoundary() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "chef", "saint", "poisoner");
        var observer = session.players().getFirst().id();
        var subject = session.players().get(1);
        long event = session.ledger().roleChanged(new net.methanium.veiled.game.history.FactContext(0, MatchPhase.NIGHT_RESOLUTION, 1),
            new net.methanium.veiled.game.history.role.RoleChangeRecord(0, session.players().get(2).id(), "saint", "imp")).id();
        var subjects = List.of(new PublicBooleanDomains.HistoricalSubject(subject.id(), true, event));
        var domain = PublicBooleanDomains.anyRegistration(observer, subjects, RoleArchetype.INSTIGATOR);
        var before = domain.candidates(session, null);

        subject.markDead();
        session.ledger().roleChanged(new net.methanium.veiled.game.history.FactContext(0, MatchPhase.FREE_DAY, 2),
            new net.methanium.veiled.game.history.role.RoleChangeRecord(0, subject.id(), "monk", "imp"));
        assertEquals(before, domain.candidates(session, null));
    }

    @Test
    void failedProducerNeverPreparesItsDomainOrConsumesItsUse() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
        var actor = session.players().getFirst();
        var preparations = new java.util.concurrent.atomic.AtomicInteger();
        var counting = countingDomain(preparations);
        var definition = net.methanium.veiled.game.fixtures.RoleAbilityTestSupport.postLethalEvent("failing_info",
            net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger.ACTIVE_NIGHT, (context, intent, output) -> {
                output.observe(request(intent.actorId(), InformationValue.yesNo(true), counting));
                return false;
            });
        var ability = new net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance(definition);
        PlayerTestAccess.addAbility(actor, ability);
        var result = new net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor(session).execute(
            new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(actor.id(), ability.instanceId(),
                new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget()), null);
        session.effects().apply(List.of(result), net.methanium.veiled.game.mechanics.death.model.DeathCause.ABILITY);

        assertFalse(result.successful());
        assertEquals(0, preparations.get());
        assertEquals(1, ability.usesRemaining());
        assertTrue(actor.knowledge().entries().isEmpty());
    }

    @Test
    void ineligibleRecipientSkipsPreparationAndFailsTheFinalCheck() {
        var session = TestSessionFactory.createConfiguredRoles("noble", "monk", "chef", "imp", "poisoner");
        var dead = session.players().get(1);
        dead.markDead();
        var preparations = new java.util.concurrent.atomic.AtomicInteger();
        var counting = countingDomain(preparations);
        assertEquals(net.methanium.veiled.game.knowledge.information.delivery.InformationGeneration.RECIPIENT_INELIGIBLE,
            resolve(session, request(dead.id(), InformationValue.yesNo(true), counting)).finish());
        assertEquals(0, preparations.get());

        var observer = session.players().getFirst();
        var truth = InformationValue.players(List.of(session.players().get(1).id(), session.players().get(2).id(),
            session.players().get(3).id()));
        var work = resolve(session, request(observer.id(), truth, PublicInformationDomains.noble(observer.id())));
        assertFalse(work.advance(new ResolutionWorkBudget(1)));
        observer.markDead();
        assertEquals(net.methanium.veiled.game.knowledge.information.delivery.InformationGeneration.RECIPIENT_INELIGIBLE, work.finish());
        assertTrue(observer.knowledge().entries().isEmpty());
    }

    @Test
    void deferredChambermaidKeepsItsSelectedRound() {
        var session = TestSessionFactory.createConfiguredRoles("chambermaid", "monk", "chef", "imp", "poisoner");
        var observer = session.players().getFirst().id();
        var targets = List.of(session.players().get(1).id(), session.players().get(3).id());
        var domain = net.methanium.veiled.game.knowledge.information.domain.PublicNightActionDomains.chambermaid(observer, targets, 0);
        var atSelection = domain.candidates(session, null);

        SessionTestAccess.advanceRound(session);
        SessionTestAccess.advanceRound(session);
        assertEquals(atSelection, finishInSlices(domain.beginPreparation(session,
            request(observer, atSelection.getFirst(), domain), null)).values());
    }

    @Test
    void acquiredInformationYieldsWithoutReplayingItsPreparation() {
        var session = ExpandedRoleTestSupport.session("imp", "monk", "chef", "saint", "poisoner");
        var player = session.players().get(1);
        var request = new net.methanium.veiled.game.content.role.transition.RoleAcquisitionService.AcquisitionRequest(
            net.methanium.veiled.game.content.role.transition.policy.AcquisitionDescriptor.Kind.ADMINISTRATIVE,
            net.methanium.veiled.game.participant.admin.TeamPolicy.ROLE_DEFAULT, null);
        var acquisitions = session.roleAcquisitions();
        var synchronous = acquisitions.prepare(player.id(), session.content().role("noble"), request);
        var work = acquisitions.beginPrepare(player.id(), session.content().role("noble"), request);
        slices(work);
        var plan = work.completedValue();
        assertEquals(truths(synchronous), truths(plan));
        assertFalse(truths(plan).isEmpty());

        acquisitions.commit(plan);
        assertTrue(slices(acquisitions.beginDeliverInformation(plan)) > 1);
        assertEquals(List.of(truths(plan).getFirst()), player.knowledge().entries().stream()
            .filter(entry -> entry.source().equals("noble_info")).map(entry -> entry.value()).toList());
    }

    @Test
    void administrativeAcquisitionReportsPendingUntilItsInformationIsDelivered() {
        SystemProperties.with("veiled.resolution.operationsPerTick", "1", () -> {
            var session = ExpandedRoleTestSupport.session("imp", "monk", "chef", "saint", "poisoner");
            SessionTestAccess.beginFreeDay(session, 0);
            var player = session.players().get(1);
            var result = session.adminRoles().set(player.id(), "noble", net.methanium.veiled.game.participant.admin.TeamPolicy.ROLE_DEFAULT,
                new net.methanium.veiled.game.participant.admin.AdminActor(UUID.randomUUID(), "admin"), "test");
            assertEquals(net.methanium.veiled.game.participant.admin.AdminResult.Code.PENDING, result.code());
            assertTrue(session.auditEntries().stream().noneMatch(entry -> entry.type().equals("admin_role_change")));

            for (long tick = 1; tick < 100_000 && !session.resolution().stable(); tick++) session.resolution().pumpForTick(tick);
            assertTrue(session.resolution().stable(), session.resolution().failure());
            assertEquals("noble", player.role().definition().id());
            assertEquals(1, player.knowledge().entries().stream().filter(entry -> entry.source().equals("noble_info")).count());
            assertTrue(session.auditEntries().stream().anyMatch(entry -> entry.type().equals("admin_role_change")
                && entry.data().contains("APPLIED")));
        });
    }

    @Test
    void borrowedPotentialManInformationYieldsWithoutReplayingDraws() {
        for (long seed = 0; seed < 4; seed++) assertEquals(potentialMan(seed, Long.MAX_VALUE), potentialMan(seed, 1));
    }

    private static List<Object> potentialMan(long seed, long allowance) {
        var session = TestSessionFactory.createConfiguredRoles(seed, TestSessionFactory.fastConfig().build(), Set.of(),
            "potential_man_villager", "imp", "monk", "chef", "poisoner");
        session.players().forEach(player -> ExpandedRoleTestSupport.assign(session, player, player.role().definition()));
        SessionTestAccess.advanceRound(session);
        var actor = session.players().getFirst();
        var ability = ExpandedRoleTestSupport.ability(actor, "potential_man_info");
        var work = new net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor(session).begin(
            new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(actor.id(), ability.instanceId(),
                new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget()), null);
        while (!work.advance(new ResolutionWorkBudget(allowance))) {}
        var observation = work.completedValue().effects().observations().getFirst();
        return List.of(observation.mechanicalValue().receivedInformation().sourceId(), observation.forceUnreliable(),
            session.random().nextLong());
    }

    private static List<InformationValue> truths(net.methanium.veiled.game.content.role.transition.RoleAcquisitionService.Plan plan) {
        return plan.information().stream().flatMap(info -> info.observations().stream())
            .map(ObservationRequest::mechanicalValue).toList();
    }

    private static ExactWork<net.methanium.veiled.game.knowledge.information.delivery.InformationGeneration> resolve(
            GameSession session, ObservationRequest request) {
        return session.information().beginResolve(request, net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming.IMMEDIATE,
            "test_info", net.methanium.veiled.game.knowledge.information.delivery.InformationProvenance.empty(), session.round(), null);
    }

    @Test
    void cancelledCaptureReleasesItsKnowledgeLease() {
        var session = TestSessionFactory.createConfiguredRoles("noble", "monk", "chef", "imp", "poisoner");
        var observer = session.players().getFirst();
        var domain = PublicInformationDomains.noble(observer.id());
        var truth = InformationValue.players(List.of(session.players().get(1).id(), session.players().get(2).id(),
            session.players().get(3).id()));
        var work = domain.beginPreparation(session, request(observer.id(), truth, domain), null);
        assertFalse(work.advance(new ResolutionWorkBudget(0)));
        work.cancel();

        var history = observer.knowledge().history();
        history.pruneRetiredThrough(history.revision());
        assertEquals(history.revision(), history.oldestBaselineRevision());
    }

    @Test
    void initialNightSpyYieldsAndDeliversOnce() {
        SystemProperties.with("veiled.resolution.operationsPerTick", "1", () -> {
            var session = ExpandedRoleTestSupport.session("spy", "imp", "monk", "chef", "poisoner");
            var spy = session.players().getFirst();
            SessionTestAccess.beginInitialNight(session, 0);
            assertEquals(PublicResolutionProgress.PROCESSING, session.resolution().publicProgress());
            assertEquals(0, spyEntries(spy));

            long tick = 1;
            for (; tick < 1_000_000 && !session.resolution().stable(); tick++) {
                assertEquals(MatchPhase.NIGHT_SELECTION, session.phase());
                session.tick(tick);
            }
            assertTrue(session.resolution().stable(), session.resolution().failure());
            assertEquals(1, spyEntries(spy));
            assertFalse(session.ledger().grimoireOpportunitiesTonight(0).isEmpty());
            session.tick(tick);
            assertEquals(1, spyEntries(spy));
        });
    }

    @Test
    void morningHarbingerDeclarationsPreserveOrderAndRandomStreamAcrossBudgets() {
        var ordinary = harbingerMorning("10000");
        assertEquals(ordinary, harbingerMorning("1"));
    }

    private static long harbingerMorning(String allowance) {
        var random = new long[1];
        SystemProperties.with("veiled.resolution.operationsPerTick", allowance, () -> {
            var session = ExpandedRoleTestSupport.session("harbinger", "monk", "soldier", "empath", "washerwoman");
            var source = session.players().getFirst();
            var firstTarget = session.players().get(2).id();
            var secondTarget = session.players().get(1).id();
            SessionTestAccess.beginInitialNight(session, 0);
            long tick = 1;
            while (!session.resolution().stable() && tick < 10_000) session.tick(tick++);
            assertTrue(session.resolution().stable(), session.resolution().failure());
            var context = session.factContext();
            session.ledger().causalFact(context, new HarbingerMark(source.id(), firstTarget, 0, source.roleGeneration()));
            session.ledger().causalFact(context, new HarbingerMark(source.id(), secondTarget, 0, source.roleGeneration()));
            session.forceCloseNightSelection();
            while (session.phase() != MatchPhase.FREE_DAY && tick < 10_000) session.tick(tick++);

            assertEquals(MatchPhase.FREE_DAY, session.phase(), session.resolution().failure());
            assertEquals(List.of(session.playerName(firstTarget), session.playerName(secondTarget)),
                session.publicDeclarations().stream().map(PublicDeclaration::argument).toList());
            var host = (EngineTestHost) session.host();
            assertEquals(2, host.publicSplashes.stream().filter(splash -> splash.title().equals("public.veiled.harbinger.title")).count());
            random[0] = session.random().nextLong();
        });
        return random[0];
    }

    @Test
    void stageCostsAreMeasuredSeparately() {
        var session = TestSessionFactory.createConfiguredRoles("noble", "monk", "chef", "imp", "poisoner", "saint", "soldier");
        var observer = session.players().getFirst().id();
        long capture = slices(PublicWorldQuery.beginCapture(session, observer, Set.of()));
        var world = PublicWorldQuery.beginCapture(session, observer, Set.of()).finish();
        var eligible = world.seats().stream().filter(id -> !id.equals(observer)).toList();
        long query = slices(new PublicWorldQuery(world).registration(eligible.getFirst(), identity -> identity.team() == Team.BAD).beginWork());
        var inputs = new NobleInputs(world, eligible, null);
        long enumeration = slices(inputs.beginEnumeration());
        var values = inputs.enumerate();
        var truth = values.getFirst();
        long started = System.nanoTime();
        PreparedInformationDomain.validateValues(request(observer, truth, null), values);
        long validation = System.nanoTime() - started;

        assertTrue(capture > 0 && query > 0 && enumeration > query);
        System.out.printf("noble stages: capture=%d ops, single query=%d ops, enumeration=%d ops, values=%d, validation=%d ns%n",
            capture, query, enumeration, values.size(), validation);
    }

    private static InformationDomain countingDomain(java.util.concurrent.atomic.AtomicInteger preparations) {
        return (current, request) -> {
            preparations.incrementAndGet();
            return List.of(request.mechanicalValue());
        };
    }


    private static long slices(ExactWork<?> work) {
        long slices = 0;
        while (!work.advance(new ResolutionWorkBudget(1))) slices++;
        return slices + 1;
    }

    private static long spyEntries(net.methanium.veiled.game.participant.player.GamePlayer spy) {
        return spy.knowledge().entries().stream().filter(entry -> entry.source().equals("spy_grimoire")).count();
    }

    private static void assertSameAcrossAllowances(GameSession session, InformationDomain domain, ObservationRequest template) {
        var request = request(template.observer(), template.mechanicalValue(), domain);
        var synchronous = domain.candidates(session, request);
        var work = domain.beginPreparation(session, request, null);
        assertFalse(work.advance(new ResolutionWorkBudget(0)));
        assertEquals(synchronous, finishInSlices(work).values());
    }

    private static PreparedInformationDomain finishInSlices(ExactWork<PreparedInformationDomain> work) {
        for (int slice = 0; slice < 1_000_000; slice++) {
            if (work.advance(new ResolutionWorkBudget(1))) return work.completedValue();
        }
        throw new AssertionError("Domain did not terminate");
    }

    private static ObservationRequest request(UUID observer, InformationValue truth, InformationDomain domain) {
        return ObservationRequest.modifiable(observer, InformationSubject.none(), ObservationType.CUSTOM, truth,
            InformationRecipientPolicy.ALIVE_ONLY, domain == null ? InformationDomains.values(List.of(truth)) : domain);
    }

    // The previous Noble provider, copied as a migration oracle.
    private static List<InformationValue> legacyNoble(GameSession session, UUID observer, ObservationRequest request) {
        return InformationDomains.playerList(3, player -> !player.id().equals(observer))
            .candidates(session, request).stream()
            .filter(value -> value.players().stream().anyMatch(evil -> {
                var world = new PublicWorldQuery(session, observer);
                value.players().forEach(player -> world.registration(player,
                    identity -> identity.team() == (player.equals(evil) ? Team.BAD : Team.GOOD)));
                return world.possible();
            })).toList();
    }
}
