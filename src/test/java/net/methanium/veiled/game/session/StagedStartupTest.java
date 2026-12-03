package net.methanium.veiled.game.session;

import net.methanium.veiled.game.mechanics.meeting.HandStateService;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.contract.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.contract.MatchHost;
import net.methanium.veiled.game.session.contract.PhasePreparationRequest;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.fixtures.EngineTestHost;
import net.methanium.veiled.game.fixtures.FakeMatchHost;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

import net.methanium.veiled.server.match.*;

import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StagedStartupTest {
    @Test void preparedSessionCannotTickAndInitialNightClockBeginsAtActivation() {
        var base = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var clock = new AtomicLong(100);
        var delegate = new FakeMatchHost();
        var host = (MatchHost) Proxy.newProxyInstance(MatchHost.class.getClassLoader(), new Class<?>[] {MatchHost.class},
            (proxy, method, arguments) -> method.getName().equals("currentTick") ? clock.get() : method.invoke(delegate, arguments));
        var session = withHost(base, host);
        session.prepareRules();
        Map<UUID, String> assigned = new LinkedHashMap<>();
        session.players().forEach(player -> assigned.put(player.id(), player.role().startingDefinition().id()));
        assertEquals(MatchPhase.STARTING, session.phase());
        clock.set(10_000); session.tick(10_000);
        assertEquals(MatchPhase.STARTING, session.phase());
        assertNotEquals(10_000, session.currentTick());
        var first = session.players().getFirst();
        session.initializeParticipant(first.id());
        assertThrows(IllegalStateException.class, session::activate);
        for (var player : session.players()) if (!player.id().equals(first.id())) session.initializeParticipant(player.id());
        session.activate();
        assertEquals(10_000, session.currentTick());
        assertEquals(MatchPhase.NIGHT_SELECTION, session.phase());
        assertFalse(session.phaseDeadlineExpired());
        session.players().forEach(player -> assertEquals(assigned.get(player.id()), player.role().startingDefinition().id()));
        assertThrows(IllegalStateException.class, session::activate);
        session.shutdown();
        assertTrue(session.readyForWorldRelease());
    }

    @Test void requiredStartupPromptPrecedesNightPreparationHold() {
        var host = new GateHost();
        host.tick = 20;
        var session = withHost(TestSessionFactory.createConfiguredRoles("heir", "monk", "imp", "soldier"), host);
        session.prepareRules();
        for (var player : session.players()) session.initializeParticipant(player.id());
        session.prepareActivation();
        session.tick(host.tick);
        assertTrue(session.prompts().pending().isEmpty());
        assertNull(host.request);

        session.commitActivation(host.tick);
        var heir = session.players().getFirst();
        var prompt = session.prompts().pending().stream().filter(candidate -> candidate.player().equals(heir.id()))
            .findFirst().orElseThrow();
        assertEquals("heir_patron", session.findAbility(heir, prompt.abilityInstance()).definition().id());
        assertTrue(session.participantInputsCommitted());
        assertFalse(session.phasePreparationPending());
        session.answerPrompt(heir.id(), prompt.promptId(), new AbilityTarget.PlayerTarget(session.players().get(1).id()));

        for (int attempt = 0; attempt < 20 && host.request == null; attempt++) session.tick(++host.tick);
        assertTrue(session.phasePreparationPending());
        assertEquals(MatchPhase.STARTING, session.phase());
        assertEquals(MatchPhase.NIGHT_SELECTION, session.portalPhase());
        assertEquals(MatchPhase.STARTING, host.request.source());
        assertThrows(net.methanium.veiled.game.session.error.GameRuleException.class, session::requirePlayerInputs);
        long heldTick = session.currentTick();
        session.tick(host.tick += 100);
        assertEquals(heldTick, session.currentTick());
        assertEquals(1, host.starts);

        host.ready = true;
        session.tick(++host.tick);
        assertEquals(MatchPhase.NIGHT_SELECTION, session.phase());
        assertEquals(heldTick, session.currentTick());
        assertFalse(session.phasePreparationPending());
        assertEquals(1, host.commits);
    }

    @Test void permanentErrorOnFirstPreparationPollReleasesTheRequest() {
        var host = new GateHost();
        host.failure = new IllegalStateException("Portal geometry is no longer available");
        var session = withHost(TestSessionFactory.createConfiguredRoles("monk", "imp", "soldier"), host);
        session.prepareRules();
        session.players().forEach(player -> session.initializeParticipant(player.id()));

        assertSame(host.failure, assertThrows(IllegalStateException.class, session::activate));
        assertEquals(1, host.starts);
        assertEquals(1, host.cancellations);
        assertEquals(MatchPhase.STARTING, session.phase());
        assertFalse(session.phasePreparationPending());
    }

    @Test void endingDuringAnOpeningPromptCancelsTheReservedNight() {
        var host = new GateHost();
        var session = withHost(TestSessionFactory.createConfiguredRoles("heir", "monk", "imp", "soldier"), host);
        session.prepareRules();
        var reserved = session.reserveInitialNightPreparation();
        session.players().forEach(player -> session.initializeParticipant(player.id()));
        session.prepareActivation();
        session.commitActivation(host.tick);

        assertFalse(session.prompts().pending().isEmpty());
        assertFalse(session.phasePreparationPending());
        session.beginGameEnd();

        assertEquals(reserved, host.cancelled);
        assertEquals(0, host.starts);
        assertEquals(MatchPhase.GAME_END, session.portalPhase());
    }

    private static GameSession withHost(GameSession base, MatchHost host) {
        var players = new LinkedHashMap<UUID, net.methanium.veiled.game.participant.player.GamePlayer>();
        base.players().forEach(player -> players.put(player.id(), player));
        return new GameSession(base.matchId(), host, base.config(), base.rosterConfiguration(), base.map(), players,
            base.roster(), base.seed(), new HandStateService(),
            new net.methanium.veiled.debug.InMemoryMatchAuditStore(), ContentCatalog.fromRegistries());
    }

    private static final class GateHost extends EngineTestHost {
        PhasePreparationRequest request, cancelled;
        RuntimeException failure;
        boolean ready;
        int starts, commits, cancellations;

        @Override public void beginPhasePreparation(PhasePreparationRequest phase) {
            request = phase;
            starts++;
        }

        @Override public boolean phasePrepared(PhasePreparationRequest phase) {
            if (failure != null) throw failure;
            return ready && phase.equals(request);
        }

        @Override public void finishPhasePreparation(PhasePreparationRequest phase, boolean committed) {
            if (request != null) assertEquals(request, phase);
            if (committed) {
                commits++;
            } else {
                cancelled = phase;
                cancellations++;
            }
        }
    }
}
