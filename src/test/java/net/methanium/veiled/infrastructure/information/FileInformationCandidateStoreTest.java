package net.methanium.veiled.infrastructure.information;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import static org.junit.jupiter.api.Assertions.*;

import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.fixtures.EngineTestHost;
import net.methanium.veiled.game.fixtures.TestAuditOutput;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.knowledge.information.delivery.InformationGeneration;
import net.methanium.veiled.game.knowledge.information.delivery.InformationProvenance;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.delivery.ReceivedInformationValue;
import net.methanium.veiled.game.knowledge.information.domain.InformationCandidateSet;
import net.methanium.veiled.game.knowledge.information.domain.InformationCandidateStore;
import net.methanium.veiled.game.knowledge.information.domain.InputInformationDomain;
import net.methanium.veiled.game.knowledge.information.domain.LookoutInputs;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.meeting.HandStateService;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileInformationCandidateStoreTest {
    @TempDir Path temporaryRoot;
    private FileInformationCandidateStore store;

    @AfterEach
    void closeStore() throws Exception {
        if (store != null) store.shutdownAfter(CompletableFuture.completedFuture(null)).get(10, TimeUnit.SECONDS);
    }

    @Test
    void spilledDomainMatchesResidentSelectionAcrossSmallSlicesAndEviction() {
        var inputs = spillInputs();
        var expected = inputs.enumerate();
        var truth = expected.getLast();
        var fixture = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var resident = replicate(fixture, null);
        store = new FileInformationCandidateStore(temporaryRoot);
        var spilled = replicate(fixture, store);
        var domain = InputInformationDomain.resumable((game, request) -> ExactWork.completed(inputs));
        var observer = fixture.players().getFirst().id();
        var request = ObservationRequest.modifiable(observer, InformationSubject.none(), ObservationType.CUSTOM,
            truth, InformationRecipientPolicy.ALIVE_ONLY, domain).forcedUnreliable();
        var prepared = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            var pending = domain.beginPreparation(spilled, request, null);
            assertFalse(pending.advance(new ResolutionWorkBudget(0)));
            while (!pending.advance(new ResolutionWorkBudget(1))) Thread.yield();
            return pending.completedValue();
        });

        var candidates = prepared.candidates();
        assertTrue(candidates.requiresResumableRead());
        assertEquals(BigInteger.valueOf(expected.size()), candidates.candidateCount());
        var cursor = candidates.firstPage();
        var first = candidates.beginRead(cursor).finish();
        int offset = 0;
        while (cursor != null) {
            var page = candidates.beginRead(cursor).finish();
            assertEquals(expected.subList(offset, offset + page.values().size()), page.values());
            offset += page.values().size();
            cursor = page.next();
        }
        assertTrue(offset > 128 * 4);
        assertNotSame(first, candidates.beginRead(candidates.firstPage()).finish());
        assertEquals(first, candidates.beginRead(candidates.firstPage()).finish());
        assertEquals(truth, candidates.beginReadOrdinal(candidates.candidateCount().subtract(BigInteger.ONE)).finish());

        var cancelled = spilled.information().beginResolve(request.withPreparedDomain(prepared), DeliveryTiming.NEXT_MORNING,
            "test_reading", InformationProvenance.empty(), 1, null);
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            while (true) {
                assertFalse(cancelled.advance(new ResolutionWorkBudget(1)));
                try (var ignored = spilled.random().reserveIndex(BigInteger.ONE)) {
                    Thread.yield();
                } catch (IllegalStateException reserved) {
                    break;
                }
            }
        });
        cancelled.cancel();
        assertTrue(spilled.player(observer).knowledge().entries().isEmpty());

        var operation = spilled.information().beginResolve(request.withPreparedDomain(prepared), DeliveryTiming.NEXT_MORNING,
            "test_reading", InformationProvenance.empty(), 1, null);
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            while (!operation.advance(new ResolutionWorkBudget(1))) Thread.yield();
        });
        assertEquals(InformationGeneration.GENERATED, operation.completedValue());
        assertEquals(InformationGeneration.GENERATED, resident.information().resolve(
            request, DeliveryTiming.NEXT_MORNING, "test_reading", InformationProvenance.empty(), 1));
        spilled.schedule().deliverMorning(1);
        resident.schedule().deliverMorning(1);
        assertEquals(resident.player(observer).knowledge().entries().getLast().value(),
            spilled.player(observer).knowledge().entries().getLast().value());
        assertSame(candidates, spilled.player(observer).knowledge().entries().getLast().candidates());
        assertEquals(resident.random().nextLong(), spilled.random().nextLong());
    }

    @Test
    void spilledPacketDeduplicationKeepsFirstOrdinalsAndAppendsMissingTruth() {
        var fixture = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        store = new FileInformationCandidateStore(temporaryRoot);
        var spilled = replicate(fixture, store);
        var recipient = fixture.players().getFirst().id();
        var subject = InformationSubject.none();
        var raw = IntStream.range(0, 400).map(index -> index % 201).mapToObj(InformationValue::integer).toList();
        var missing = InformationValue.integer(-1);
        var packet = new ReceivedInformationValue(recipient, ObservationType.COUNT_RESULT, subject, missing, "original");
        var truth = InformationValue.receivedInformation(packet);
        var domain = InputInformationDomain.copiedPacket(new InformationCandidateSet(raw), packet);
        var request = ObservationRequest.modifiable(recipient, subject, ObservationType.CUSTOM, truth,
            InformationRecipientPolicy.ALIVE_ONLY, domain);
        var prepared = domain.prepare(spilled, request, null);

        assertTrue(prepared.candidates().requiresResumableRead());
        assertEquals(BigInteger.valueOf(202), prepared.candidates().candidateCount());
        assertEquals(truth, prepared.values().getLast());
        assertEquals(raw.stream().distinct().toList(), prepared.values().subList(0, 201).stream()
            .map(value -> value.receivedInformation().deliveredValue()).toList());
        assertSame(prepared, domain.prepare(spilled, request, prepared));
    }

    @Test
    void pageRoundTripPreservesPacketMetadataAndRejectsOversizedEncoding() throws java.io.IOException {
        store = new FileInformationCandidateStore(temporaryRoot);
        var writer = store.open();
        var recipient = new UUID(0, 1);
        var subject = InformationSubject.players(List.of(new UUID(0, 2), new UUID(0, 3)));
        var packet = InformationValue.receivedInformation(new ReceivedInformationValue(
            recipient, ObservationType.PLAYER_ROLE, subject, InformationValue.role("monk"), "reading"));
        writer.append(List.of(packet, packet)).finish();

        assertEquals(List.of(packet, packet), writer.seal().beginRead(0).finish());
        try (var entries = Files.list(temporaryRoot)) {
            assertEquals(1, entries.count());
        }

        var oversized = store.open();
        try {
            assertThrows(RuntimeException.class, () -> oversized.append(
                List.of(InformationValue.text("x".repeat(4 * 1024 * 1024)))).finish());
        } finally {
            oversized.cancel();
        }
    }

    @Test
    void retriesRejectedWriterAndDistinctCleanupOnTheNextOwnerTick() throws Exception {
        var io = new WorldIoExecutor("candidate-cleanup-test", 1);
        store = new FileInformationCandidateStore(temporaryRoot, io);
        var writer = store.open();
        var unique = store.openUniqueValues();
        var page = List.of(InformationValue.integer(1));
        writer.append(page).finish();
        unique.beginFilter(page).finish();

        var entered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        holdWorker(io, entered, resume);
        WorldIoExecutor.Submission<Void> queued;
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            queued = io.submit(() -> null);
            assertTrue(queued.admitted());
            writer.cancel();
            unique.close();
            store.tickCleanup();

            try (var files = Files.list(temporaryRoot)) {
                assertEquals(2, files.count());
            }
        } finally {
            resume.countDown();
        }

        queued.workerFinished().get(10, TimeUnit.SECONDS);
        store.tickCleanup();
        io.drain().get(10, TimeUnit.SECONDS);
        try (var files = Files.list(temporaryRoot)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void shutdownCleansRejectedSpillsAfterAnAdmittedReadFromARetainedSet() throws Exception {
        var executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1),
            Thread.ofPlatform().daemon(true).factory());
        var io = new WorldIoExecutor(executor);
        store = new FileInformationCandidateStore(temporaryRoot, io);
        var unrelated = Files.createDirectory(temporaryRoot.resolve("veiled-information-unrelated"));
        var inputs = spillInputs();
        var expected = inputs.enumerate().getFirst();
        var fixture = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var domain = InputInformationDomain.resumable((game, request) -> ExactWork.completed(inputs));
        var request = ObservationRequest.modifiable(fixture.players().getFirst().id(), InformationSubject.none(),
            ObservationType.CUSTOM, expected, InformationRecipientPolicy.ALIVE_ONLY, domain);
        var candidates = domain.prepare(replicate(fixture, store), request, null).candidates();
        assertTrue(candidates.requiresResumableRead());

        var unique = store.openUniqueValues();
        unique.beginFilter(List.of(expected)).finish();
        var entered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var readers = new CompletableFuture<Void>();
        holdWorker(io, entered, resume);
        try (var lease = candidates.retain()) {
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            var read = lease.beginReadOrdinal(BigInteger.ZERO);
            assertFalse(read.advance(new ResolutionWorkBudget(8)));
            assertEquals(1, executor.getQueue().size());
            unique.close();
            store.tickCleanup();

            var shutdown = store.shutdownAfter(readers);
            assertFalse(executor.isShutdown());
            readers.complete(null);
            assertTrue(executor.isShutdown());
            assertFalse(shutdown.isDone());
            try (var files = Files.list(temporaryRoot)) {
                assertEquals(3, files.count());
            }

            resume.countDown();
            assertEquals(expected, read.finish());
            shutdown.get(10, TimeUnit.SECONDS);
            try (var files = Files.list(temporaryRoot)) {
                assertEquals(List.of(unrelated), files.toList());
            }
        } finally {
            readers.complete(null);
            resume.countDown();
        }
    }

    @Test
    void shutdownRetriesTheOwnedSpillAfterATransientDeletionFailure() throws Exception {
        store = new FileInformationCandidateStore(temporaryRoot);
        try (var unique = store.openUniqueValues()) {
            unique.beginFilter(List.of(spillInputs().enumerate().getFirst())).finish();
            Path spill;
            try (var entries = Files.list(temporaryRoot)) {
                spill = entries.findFirst().orElseThrow();
            }
            try (var files = Files.list(spill)) {
                assertTrue(files.findAny().isPresent());
            }
            var blocker = Files.createFile(spill.resolve("test-blocker"));
            try {
                var shutdown = store.shutdownAfter(CompletableFuture.completedFuture(null));
                assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                    while (true) {
                        try (var files = Files.list(spill)) {
                            if (files.allMatch(blocker::equals)) break;
                        }
                        Thread.sleep(10);
                    }
                });
                assertFalse(shutdown.isDone());
                Files.delete(blocker);
                shutdown.get(10, TimeUnit.SECONDS);
                assertFalse(Files.exists(spill));
            } finally {
                Files.deleteIfExists(blocker);
            }
        }
    }

    private static LookoutInputs spillInputs() {
        var roles = IntStream.range(0, 13).mapToObj(index -> new LookoutInputs.RoleIdentity(
            "test_" + index, index % 2 == 0 ? Team.GOOD : Team.BAD)).toList();
        return new LookoutInputs(roles, Set.of("test_0", "test_4", "test_8", "test_11"));
    }

    private static void holdWorker(WorldIoExecutor io, CountDownLatch entered, CountDownLatch resume) {
        io.submit(() -> {
            entered.countDown();
            assertTrue(resume.await(10, TimeUnit.SECONDS));
            return null;
        });
    }

    private static GameSession replicate(GameSession fixture, InformationCandidateStore store) {
        var players = new LinkedHashMap<UUID, GamePlayer>();
        for (var original : fixture.players()) {
            var player = new GamePlayer(original.id(), fixture.config().deadYesVoteLimit());
            player.setSeatIndex(original.seatIndex());
            PlayerTestAccess.setRole(player, new RoleInstance(original.role().definition()));
            players.put(player.id(), player);
        }
        var host = new EngineTestHost() {
            @Override
            public InformationCandidateStore informationCandidateStore() {
                return store;
            }
        };
        return new GameSession(MatchId.create(), host, fixture.config(), fixture.rosterConfiguration(), fixture.map(),
            players, fixture.roster(), 0L, new HandStateService(), new TestAuditOutput(), fixture.content());
    }
}
