package net.methanium.veiled.game.information;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import static org.junit.jupiter.api.Assertions.*;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.knowledge.information.delivery.InformationGeneration;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.delivery.ReceivedInformationValue;
import net.methanium.veiled.game.knowledge.information.domain.DomainInputs;
import net.methanium.veiled.game.knowledge.information.domain.InformationCandidateSet;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomain;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomains;
import net.methanium.veiled.game.knowledge.information.domain.InputInformationDomain;
import net.methanium.veiled.game.knowledge.information.domain.LiteralInputs;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.AbilityExecutionMode;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.fixtures.RoleAbilityTestSupport;
import net.methanium.veiled.game.session.state.GameSession;
import org.junit.jupiter.api.Test;

class PreparedInformationDomainTest {
    private static final InformationValue YES = InformationValue.yesNo(true);
    private static final InformationValue NO = InformationValue.yesNo(false);

    @Test
    void packetProjectionReadsInOrderAndKeepsDuplicates() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var candidates = List.of(NO, NO, YES, NO);
        var domain = InformationDomains.values(candidates);
        var request = request(session, domain);
        var original = domain.prepare(session, request, null);
        var template = new ReceivedInformationValue(request.observer(), request.type(), request.subject(), YES, "borrowed");
        var projectedRequest = ObservationRequest.modifiable(request.observer(), InformationSubject.none(),
            ObservationType.CUSTOM, InformationValue.receivedInformation(template), request.recipientPolicy(), domain);
        var projected = original.beginPacketProjection(projectedRequest, template, null).finish();
        var work = projected.candidates().beginReadOrdinal(BigInteger.TWO);

        assertFalse(work.advance(new ResolutionWorkBudget(0)));
        assertTrue(work.advance(new ResolutionWorkBudget(2)));
        assertEquals(projectedRequest.mechanicalValue(), work.completedValue());
        assertEquals(candidates, projected.values().stream().map(value -> value.receivedInformation().deliveredValue()).toList());
        assertSame(projected, original.beginPacketProjection(projectedRequest, template, projected).finish());
    }

    @Test
    void literalPreparationPreservesBindingAndOrderedDuplicates() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var domain = InformationDomains.values(List.of(NO, YES, NO));
        var request = request(session, domain);
        var early = domain.prepare(session, request, null);
        var effective = request.withPreparedDomain(early).forcedUnreliable();

        assertSame(early, domain.prepare(session, effective, effective.preparedDomain()));
        assertEquals(List.of(NO, YES, NO), early.values());

        var differentSubject = ObservationRequest.modifiable(request.observer(),
            InformationSubject.of(session.players().getLast().id()), request.type(),
            request.mechanicalValue(), request.recipientPolicy(), domain);
        assertNotSame(early, domain.prepare(session, differentSubject, early));
        var otherMatch = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        assertNotSame(early, domain.prepare(otherMatch, effective, early));
    }

    @Test
    void legacyValidationRunsAgainAtGenerationAndMorningKeepsThoseValues() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var values = new AtomicReference<>(List.of(YES));
        var validations = new AtomicInteger();
        InformationDomain domain = new InformationDomain() {
            @Override
            public List<InformationValue> candidates(GameSession session, ObservationRequest request) {
                return fail("use the provider's validation override");
            }

            @Override
            public List<InformationValue> validatedCandidates(GameSession session, ObservationRequest request) {
                validations.incrementAndGet();
                return values.get();
            }
        };
        var request = request(session, domain);
        var early = domain.prepare(session, request, null);
        values.set(List.of(NO, YES, NO));

        assertEquals(InformationGeneration.GENERATED, session.information().resolve(
            request.withPreparedDomain(early).forcedUnreliable(), DeliveryTiming.NEXT_MORNING, "test_reading"));
        values.set(List.of(YES));
        session.schedule().deliverMorning(1);

        assertEquals(2, validations.get());
        assertEquals(List.of(NO, YES, NO),
            session.players().getFirst().knowledge().entries().getLast().plausibleValues());
    }

    @Test
    void preparedAndLegacyDrawsLeaveTheRandomStreamInTheSameState() {
        var prepared = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var legacy = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        for (var values : List.of(List.of(YES), List.of(NO, YES, NO))) {
            var request = request(prepared, InformationDomains.values(values)).forcedUnreliable();
            var early = request.domain().prepare(prepared, request, null);
            prepared.information().resolve(request.withPreparedDomain(early), DeliveryTiming.IMMEDIATE, "test_reading");
            legacy.information().resolve(request(legacy, (game, pending) -> values).forcedUnreliable(),
                DeliveryTiming.IMMEDIATE, "test_reading");

            assertEquals(legacy.players().getFirst().knowledge().entries().getLast().value(),
                prepared.players().getFirst().knowledge().entries().getLast().value());
        }
        assertEquals(legacy.random().nextLong(), prepared.random().nextLong());
    }

    @Test
    void deadRecipientSkipsLateDomainPreparation() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var observer = session.players().getFirst();
        var request = request(session, (game, pending) -> fail("ineligible recipient evaluated a domain"));
        observer.markDead();

        assertEquals(InformationGeneration.RECIPIENT_INELIGIBLE,
            session.information().resolve(request, DeliveryTiming.IMMEDIATE, "test_reading"));
    }

    @Test
    void abilityEffectsCarryPreparationThroughUnreliableDelivery() {
        var session = TestSessionFactory.createLegacyConfiguredRoles("monk", "imp", "saint");
        var captures = new AtomicInteger();
        var domain = new InputInformationDomain() {
            @Override
            protected DomainInputs capture(GameSession game, ObservationRequest request) {
                if (captures.incrementAndGet() > 1) {
                    assertNotNull(request.preparedDomain());
                    assertTrue(request.forceUnreliable());
                }
                return new LiteralInputs(List.of(NO, YES, NO));
            }
        };
        var ability = ability(session, domain, true);
        ability.setExecutionMode(AbilityExecutionMode.DUD);
        var result = new AbilityExecutor(session).execute(intent(session, ability), null);

        assertTrue(result.successful());
        assertEquals(1, captures.get());
        var prepared = result.effects().observations().getFirst().preparedDomain();
        assertNotNull(prepared);

        session.effects().apply(List.of(result), DeathCause.ABILITY);
        var entry = session.players().getFirst().knowledge().entries().getLast();
        assertEquals(2, captures.get());
        assertSame(prepared.values(), entry.plausibleValues());
        assertSame(prepared.candidates(), entry.candidates());
    }

    @Test
    void delayedKnowledgeRetainsThePreparedCandidateSetAcrossPageReads() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var values = IntStream.range(0, 380)
            .mapToObj(index -> index < 240 ? NO : YES).toList();
        var domain = InformationDomains.values(values);
        var request = request(session, domain).forcedUnreliable();
        var prepared = domain.prepare(session, request, null);
        session.information().resolve(request.withPreparedDomain(prepared), DeliveryTiming.NEXT_MORNING, "test_reading");
        session.schedule().deliverMorning(1);

        var candidates = session.players().getFirst().knowledge().entries().getLast().candidates();
        assertSame(prepared.candidates(), candidates);
        assertEquals(BigInteger.valueOf(values.size()), candidates.candidateCount());
        var cursor = candidates.firstPage();
        var actual = new ArrayList<InformationValue>();
        while (cursor != null) {
            var read = candidates.beginRead(cursor);
            assertFalse(read.advance(new ResolutionWorkBudget(0)));
            var page = read.finish();
            actual.addAll(page.values());
            cursor = page.next();
        }
        assertEquals(values, actual);
        assertEquals(NO, candidates.beginReadOrdinal(BigInteger.valueOf(239)).finish());
        assertEquals(YES, candidates.beginReadOrdinal(BigInteger.valueOf(240)).finish());
        assertThrows(IllegalArgumentException.class, () -> candidates.beginRead(
            new InformationCandidateSet(values).firstPage()));
    }

    @Test
    void malformedSuccessfulDomainsFailBeforeConsumptionAndFailedProducersSkipPreparation() {
        var session = TestSessionFactory.createLegacyConfiguredRoles("monk", "imp", "saint");
        var executor = new AbilityExecutor(session);
        List<List<InformationValue>> malformed = List.of(List.of(), List.of(YES, InformationValue.integer(0)), List.of(NO));
        for (var values : malformed) {
            var ability = ability(session, (game, request) -> values, true);
            assertThrows(IllegalStateException.class, () -> executor.execute(intent(session, ability), null));
            assertEquals(1, ability.usesRemaining());
        }

        var failed = ability(session, (game, request) -> fail("failed producer evaluated a domain"), false);
        var result = executor.execute(intent(session, failed), null);
        assertFalse(result.successful());
        session.effects().apply(List.of(result), DeathCause.ABILITY);
        assertTrue(session.players().getFirst().knowledge().entries().isEmpty());
    }

    private static AbilityInstance ability(GameSession session, InformationDomain domain, boolean success) {
        var template = RoleAbilityTestSupport.postLethalEvent("test_reading", AbilityTrigger.ACTIVE_NIGHT,
            (context, intent, output) -> {
                output.observe(request(session, domain));
                return success;
            });
        var definition = new AbilityDefinition(template.id(), template.nameTranslationKey(), template.descriptionTranslationKey(),
            template.trigger(), template.input(), template.lifecycle(), template.effect(), template.availabilityRule(),
            template.triggerInteraction(), template.promptVisibility(), template.actionVisibility(), template.eventRule(),
            DysfunctionPolicy.UNRELIABLE_INFORMATION);
        var ability = new AbilityInstance(definition);
        PlayerTestAccess.addAbility(session.players().getFirst(), ability);
        return ability;
    }

    private static AbilityIntent intent(GameSession session, AbilityInstance ability) {
        return new AbilityIntent(session.players().getFirst().id(), ability.instanceId(), new AbilityTarget.NoTarget());
    }

    private static ObservationRequest request(GameSession session, InformationDomain domain) {
        return ObservationRequest.modifiable(session.players().getFirst().id(), InformationSubject.none(),
            ObservationType.BOOLEAN_RESULT, YES, InformationRecipientPolicy.ALIVE_ONLY, domain);
    }
}
