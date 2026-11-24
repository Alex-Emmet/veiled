package net.methanium.veiled.server;

import java.util.UUID;
import net.methanium.veiled.server.match.MatchBoundaryAdmission;
import net.methanium.veiled.server.match.MatchRosterPreparation;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.server.setup.WaitingRoster;

import net.methanium.veiled.game.session.error.GameRuleException;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.connection.*;

import net.methanium.veiled.server.runtime.*;
import net.methanium.veiled.server.setup.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import net.methanium.veiled.config.validation.ConfigValidator;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.server.lifecycle.ActiveMatch;
import net.methanium.veiled.infrastructure.world.api.MatchWorlds;
import net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress;
import net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage;
import net.methanium.veiled.debug.performance.*;


public final class MatchStartupCoordinator {
    private MatchStartupPorts.Ports ports;
    public static final class PendingMatchStart {
        private final MatchId matchId;
        private final UUID initiatedBy;
        private MatchPreparationProgress progress = MatchPreparationProgress.stage(MatchPreparationStage.CREATING_RUNTIME);
        private final java.util.function.LongSupplier clock;
        private long stageStartedNanos;
        private StartupTrace trace;
        private StartupOutcome terminalOutcome;
        private ParticipantInitializationQueue initialization;
        private boolean rulesPrepared;
        private ClientReadinessTracker readiness;
        private boolean stopped;
        private GameSession session;
        private RuntimeMap runtime;
        private PreparedMatchRuntime prepared;
        private CompletableFuture<Void> ready;
        private WorldIoExecutor.CancellableSubmission<MatchRosterPreparation.Prepared> rosterWork;
        private StartInputs inputs;
        private ResolvedMatchSource source;

        void cancelRosterPreparation() {
            if (rosterWork != null) rosterWork.cancel();
            if (source != null) {
                source.close();
                source = null;
            }
        }
        private List<UUID> participants = List.of();
        private net.methanium.veiled.server.admin.NextMatchRoleAssignments.Snapshot rolePins =
            new net.methanium.veiled.server.admin.NextMatchRoleAssignments.Snapshot(0L, Map.of());
        List<UUID> participants() { return participants; }

        PendingMatchStart(MatchId matchId) { this(matchId, null, 0); }
        PendingMatchStart(MatchId matchId, UUID initiatedBy, long tick) {
            this(matchId, initiatedBy, tick, System::nanoTime);
        }
        PendingMatchStart(MatchId matchId, UUID initiatedBy, long tick, java.util.function.LongSupplier clock) {
            this.matchId = matchId;
            this.initiatedBy = initiatedBy;
            this.clock = clock;
            stageStartedNanos = clock.getAsLong();
            trace = new StartupTrace(PerformanceRegistry.shared, matchId.value(), 0, 0);
        }
        void updateProgress(MatchPreparationProgress value, long tick) {
            if (stopped) return;
            if (value.stage() != progress.stage()) {
                stageStartedNanos = clock.getAsLong();
                if (trace != null) {
                    trace.finish(traceStage(progress.stage()));
                    trace.begin(traceStage(value.stage()));
                }
            }
            progress = value;
            if (trace != null && value.stage() == MatchPreparationStage.LOADING_CHUNKS) {
                trace.counter("requiredChunks", value.total());
                trace.counter("completedChunks", value.completed());
            }
        }
        boolean finishOutcome(StartupOutcome outcome) {
            if (terminalOutcome != null) return false;
            terminalOutcome = java.util.Objects.requireNonNull(outcome);
            return true;
        }

        MatchPreparationProgress progress() { return progress; }
        boolean timedOut(long millis) {
            return clock.getAsLong() - stageStartedNanos >= java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(millis);
        }
        private static PerformanceStage traceStage(MatchPreparationStage stage) {
            return switch (stage) {
                case PREPARING_ROSTER -> PerformanceStage.ROSTER_PREPARE;
                case CREATING_RUNTIME -> PerformanceStage.RUNTIME_CREATE;
                case LOADING_CHUNKS -> PerformanceStage.CHUNK_PREPARE;
                case LOADING_ACOUSTICS -> PerformanceStage.ACOUSTIC_ARTIFACT_READ;
                case REMOVING_ROOM_BORDERS -> PerformanceStage.ROOM_BORDER_REMOVAL;
                case INITIALIZING_PARTICIPANTS -> PerformanceStage.PARTICIPANT_INITIALIZE;
                case WAITING_FOR_CLIENTS -> PerformanceStage.CLIENT_READINESS;
                default -> PerformanceStage.SESSION_CREATE;
            };
        }
        MatchId matchId() { return matchId; }
        GameSession session() { return session; }
        RuntimeMap runtime() { return runtime; }
        CompletableFuture<Void> ready() { return ready; }

        void prepare(MatchWorlds worlds, MapDefinition map,
                java.util.function.BooleanSupplier cancelled, java.util.concurrent.Executor executor,
                java.util.function.Function<PreparedMatchRuntime, GameSession> createSession) {
            prepare(worlds, map, cancelled, executor, createSession, () -> 0);
        }

        void prepare(MatchWorlds worlds, MapDefinition map,
                java.util.function.BooleanSupplier cancelled, java.util.concurrent.Executor executor,
                java.util.function.Function<PreparedMatchRuntime, GameSession> createSession,
                java.util.function.LongSupplier currentTick) {
            prepare(worlds, map, null, cancelled, executor, createSession, currentTick);
        }

        void prepare(MatchWorlds worlds, MapDefinition map, net.methanium.veiled.infrastructure.world.ResolvedMatchSource source,
                java.util.function.BooleanSupplier cancelled, java.util.concurrent.Executor executor,
                java.util.function.Function<PreparedMatchRuntime, GameSession> createSession,
                java.util.function.LongSupplier currentTick) {
            var creation = source == null ? worlds.createMatchWorldAsync(map, matchId) : worlds.createMatchWorldAsync(source, matchId);
            ready = creation.thenComposeAsync(world -> {
                runtime = world;
                if (stopped) {
                    worlds.cancelPreparation(world);
                    worlds.release(world);
                    return CompletableFuture.completedFuture(null);
                }
                updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.LOADING_CHUNKS), currentTick.getAsLong());
                return cancelled.getAsBoolean() ? CompletableFuture.completedFuture(null) : worlds.prepareMatchWorld(world,
                    value -> executor.execute(() -> updateProgress(value, currentTick.getAsLong())));
            }, executor).thenAcceptAsync(result -> {
                if (result == null || stopped || cancelled.getAsBoolean()) return;
                prepared = result;
                updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.PREPARING_SESSION), currentTick.getAsLong());
                try (var scope = PerformanceTimer.start(PerformanceStage.SESSION_CREATE)) { session = createSession.apply(result); }
            }, executor);
        }
    }

    private record StartInputs(long setupRevision, MapDefinition map, GameConfig config,
            RosterConfiguration roster, Set<UUID> connected, Map<UUID, String> names, long seed) {}

    record Runtime(net.minecraft.server.MinecraftServer server, MatchWorlds worlds,
            net.methanium.veiled.server.lifecycle.MatchRuntimeOwner matches,
            net.methanium.veiled.server.runtime.MatchMapSourceAccess sources,
            net.methanium.veiled.server.match.GameSessionFactory sessions,
            net.methanium.veiled.server.match.MatchLocatorPolicy locator,
            WaitingRoomCoordinator room, WaitingVoiceService voice,
            net.methanium.veiled.server.spatial.PlayerSceneTransitionService scenes,
            Runnable requireWaiting, java.util.function.Predicate<UUID> eligible,
            MatchShutdownCoordinator shutdown, Runnable bookChanged,
            java.util.function.Consumer<net.methanium.veiled.server.admin.NextMatchRoleAssignments.Snapshot> consumeRoles,
            java.util.function.Consumer<UUID> activated) {}
    private final Runtime runtime;
    MatchStartupCoordinator(Runtime runtime) { this.runtime = runtime; }
    void bind(MatchStartupPorts.Ports ports) {
        if (this.ports != null) throw new IllegalStateException("Startup inputs already bound");
        this.ports = java.util.Objects.requireNonNull(ports);
    }

    public void startGame() { startGame(null); }

    public void startGame(UUID initiatedBy, long expectedSetupRevision) {
        runtime.requireWaiting().run();
        long actual = ports.setup().configuration().setupSnapshot(net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload.PUSH).revision();
        if (actual != expectedSetupRevision) throw new GameRuleException("CONFIGURATION_STALE");
        startGame(initiatedBy);
    }

    public java.util.Optional<MatchPreparationProgress> matchPreparationProgress() {
        return runtime.matches().pending() == null ? java.util.Optional.empty() : java.util.Optional.of(runtime.matches().pending().progress());
    }

    public void startGame(UUID initiatedBy) {
        if (ports.setup().storageBusy()) throw new IllegalStateException("Map storage is busy");
        runtime.requireWaiting().run();
        if (ports.setup().saving()) throw VeiledOperationException.translated("error.veiled.setup.saving");
        GameStartCheck check = checkStart(false);
        if (!check.ready()) {
            throw VeiledOperationException.validation("error.veiled.match.start_blocked", check.issues());
        }
        ports.roster().resetHands();
        List<UUID> participants = List.copyOf(check.players());
        Set<UUID> connectedParticipants = Set.copyOf(check.connectedPlayers());
        Map<UUID, String> participantNames = Map.copyOf(check.playerNames());
        var startConfig = ports.setup().configuration().waitingConfig();
        var rosterConfiguration = startConfig.roster().configuration();
        var map = runtime.sources().requireMatchMap(startConfig.mapId());
        var effectiveConfig = ports.setup().configuration().resolveGameConfig(map, startConfig.gameOverrides());
        var parameters = MatchParameters.snapshot(effectiveConfig, rosterConfiguration);
        long seed = new java.util.SplittableRandom().nextLong();

        var matchId = MatchId.create();
        var pending = new PendingMatchStart(matchId, initiatedBy, runtime.server().getTickCount());
        pending.participants = participants;
        pending.rolePins = ports.roster().roles().nextRoleAssignmentsSnapshot();
        pending.inputs = new StartInputs(ports.setup().configuration().waitingConfigRevision(), map, effectiveConfig,
            rosterConfiguration, connectedParticipants, participantNames, seed);
        pending.trace = new StartupTrace(ports.output().performance(), matchId.value(), map.revision(), participants.size());
        pending.updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.PREPARING_ROSTER),
            runtime.server().getTickCount());
        runtime.matches().beginStart(pending);
        try {
            pending.source = runtime.sources().retainMatchSource();
            pending.rosterWork = new MatchRosterPreparation(ports.roster().content(), rosterConfiguration, parameters,
                participants, pending.rolePins.roleIds(), seed).submit();
            pending.ready = pending.rosterWork.completion().thenAccept(ignored -> {});
        } catch (RuntimeException failure) {
            finishStartOutcome(pending, StartupOutcome.FAILED, failure);
            runtime.matches().abortStart(pending);
            pending.cancelRosterPreparation();
            RuntimeException cleanupFailure = runtime.shutdown().cleanupFailedStart(
                matchId, pending.session(), pending.runtime(), runtime.server().getTickCount(), null);
            if (cleanupFailure != null) failure.addSuppressed(cleanupFailure);
            throw failure;
        }
    }

    void finishPendingMatchStart(long tick) {
        PendingMatchStart pending = runtime.matches().pending();
        if (pending == null) return;
        long limit = runtime.worlds().preparationTimeouts().forStage(pending.progress().stage());
        if (runtime.matches().cancellationRequested() || pending.timedOut(limit)) {
            abortPreparation(pending, tick, runtime.matches().cancellationRequested());
            return;
        }
        if (!pending.ready().isDone()) return;
        boolean activated = false;
        try {
            pending.ready().join();
            if (pending.rosterWork != null) {
                if (pending.rosterWork.workerFinished().isDone()) createPreparedWorld(pending, tick);
                return;
            }
            if (pending.prepared.phaseChunksReady().isCompletedExceptionally()) pending.prepared.phaseChunksReady().join();
            if (pending.initialization == null) {
                if (pending.session().players().stream().anyMatch(player -> !runtime.eligible().test(player.id())))
                    throw new IllegalStateException("Match eligibility changed during preparation");
                if (!runtime.voice().handoffReady(pending.participants())) {
                    pending.updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.HANDING_OFF_VOICE),tick);
                    return;
                }
                if (!pending.rulesPrepared) {
                // Claim the roster before any teleport. Pending sessions publish no audible pairs.
                var routing = net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(runtime.server());
                for (var participant : pending.session().players()) {
                    var player = runtime.server().getPlayerList().getPlayer(participant.id());
                    if (player != null) {
                        runtime.scenes().leave(player);
                        routing.attach(player, player.getUUID(), pending.prepared.acoustics().contextId(),
                        net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Status.PENDING,
                        net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Role.PARTICIPANT);
                    }
                }
                pending.session().prepareRules();
                pending.rulesPrepared = true;
                }
                if (!pending.session().journal().ready().isDone()) return;
                pending.session().journal().ready().join();
                pending.readiness = new ClientReadinessTracker(pending.matchId().value(),
                    pending.session().players().stream().map(net.methanium.veiled.game.participant.player.GamePlayer::id).toList());
                pending.initialization = new ParticipantInitializationQueue(
                    pending.session().playersBySeat().stream().map(net.methanium.veiled.game.participant.player.GamePlayer::id).toList(),
                    pending.session()::initializeParticipant);
                pending.updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.INITIALIZING_PARTICIPANTS), tick);
            }
            var limits = runtime.worlds().preparationLimits();
            var boundaryIssues = MatchBoundaryAdmission.issues(runtime.server(), pending.runtime().definition(), pending.participants());
            if (!boundaryIssues.isEmpty()) throw VeiledOperationException.validation("error.veiled.match.start_blocked", boundaryIssues);
            if (!pending.initialization.step(limits.participantsPerTick(), limits.participantNanosPerTick())) {
                pending.updateProgress(new MatchPreparationProgress(MatchPreparationStage.INITIALIZING_PARTICIPANTS,
                    pending.initialization.completed(), pending.session().players().size(), ""), tick);
                return;
            }
            pending.updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.WAITING_FOR_CLIENTS), tick);
            pending.session().positionController().tick(tick);
            // Publish before waiting: readiness names a boundary revision the client must accept first.
            var boundaries = net.methanium.veiled.server.ServerRuntime.get(runtime.server()).boundaries();
            boundaries.refreshAll();
            int required = 0, received = 0;
            for (var participant : pending.session().players()) {
                var player = runtime.server().getPlayerList().getPlayer(participant.id());
                participant.setConnected(player != null);
                if (player == null) continue; // Offline roster members retain roles and may rejoin the active match.
                required++;
                if (pending.readiness.acknowledged(participant.id()) && player.level() == pending.runtime().level()) { received++; continue; }
                if (pending.readiness.acknowledged(participant.id())) pending.readiness.forget(participant.id());
                var boundary = boundaries.installed(player);
                if (pending.readiness.token(participant.id()) == null && boundary.isPresent()) {
                    long token = pending.readiness.request(participant.id());
                    var house = pending.session().slot(participant).house();
                    net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
                        new net.methanium.veiled.network.payload.match.MatchClientLoadingPayload(pending.matchId().value(),
                            pending.runtime().level().dimension().identifier().toString(),
                            net.minecraft.util.Mth.floor(house.x()) >> 4, net.minecraft.util.Mth.floor(house.z()) >> 4, token,
                            boundary.get().contextId().value(), boundary.get().contextSequence(), boundary.get().boundaryRevision()));
                }
            }
            pending.updateProgress(new MatchPreparationProgress(MatchPreparationStage.WAITING_FOR_CLIENTS, received, required, ""), tick);
            if (received < required) return;
            if (!pending.prepared.phaseChunksReady().isDone()) return;
            pending.prepared.phaseChunksReady().join();
            runtime.shutdown().requireNoTermination();
            runtime.shutdown().finishRetryFailures = 0;
            runtime.shutdown().finishRetryNotBeforeTick = 0;
            pending.trace.finish(PerformanceStage.CLIENT_READINESS);
            pending.trace.begin(PerformanceStage.MATCH_ACTIVATE);
            var topology = pending.prepared.acoustics().topology();
            var houseRooms = Set.copyOf(pending.prepared.positions().houseRooms().values());
            var portalPlan = pending.prepared.portalPlan();
            if (portalPlan == null) portalPlan = net.methanium.veiled.infrastructure.acoustic.access.MatchPortalGeometryValidator
                .plan(topology, houseRooms);
            var access = new net.methanium.veiled.infrastructure.acoustic.access.MatchPortalAccessService(
                pending.session(), topology, pending.runtime().level(), portalPlan);
            var states = new net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController(
                pending.runtime().level(), access.ownership(), houseRooms, portalPlan);
            runtime.matches().beginActivation(pending, new ActiveMatch(pending.session(), pending.prepared, access, states));
            try (var ignored = PerformanceTimer.start(PerformanceStage.MATCH_ACTIVATE)) { pending.session().activate(); }
            states.synchronize(pending.session().phase());
            access.synchronize(states, pending.session().phase());
            runtime.worlds().activatePreparedRuntime(pending.runtime());
            for (var id : pending.participants()) {
                var player = runtime.server().getPlayerList().getPlayer(id);
                if (player != null && pending.initialization.initialized(id) && player.level() == pending.runtime().level())
                    runtime.room().activated(id, pending.matchId().value());
            }
            runtime.bookChanged().run();
            runtime.consumeRoles().accept(pending.rolePins);
            runtime.matches().activationSucceeded(pending);
            activated = true;
            finishStartOutcome(pending, StartupOutcome.COMPLETED, null);
        } catch (RuntimeException failure) {
            finishStartOutcome(pending, StartupOutcome.FAILED, failure);
            var failedActive = runtime.matches().abortStart(pending);
            pending.cancelRosterPreparation();
            runtime.bookChanged().run();
            ports.output().ended(pending.matchId().value());
            RuntimeException cleanup = runtime.shutdown().cleanupFailedStart(
                pending.matchId(), pending.session(), pending.runtime(), tick, failedActive);
            if (cleanup != null && cleanup != failure) failure.addSuppressed(cleanup);
            reportStartFailure(pending, failure);
        }
        if (activated) runtime.activated().accept(pending.matchId().value());
    }

    private void createPreparedWorld(PendingMatchStart pending, long tick) {
        var inputs = pending.inputs;
        if (ports.setup().configuration().waitingConfigRevision() != inputs.setupRevision()
                || ports.roster().roles().revision() != pending.rolePins.revision()
                || !inputs.map().equals(runtime.sources().matchMap(inputs.map().id()))
                || !ports.roster().snapshot().participants().equals(pending.participants)) {
            throw new GameRuleException("CONFIGURATION_STALE");
        }

        var roster = pending.rosterWork.completion().join();
        pending.rosterWork = null;
        for (var warning : roster.selectedWarnings()) {
            net.methanium.veiled.Veiled.LOGGER.info("Starting roster compatibility: {} {}", warning.code(), warning.arguments());
        }

        runtime.room().consumeReadiness();
        runtime.voice().refresh();
        pending.updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.CREATING_RUNTIME), tick);
        var source = pending.source;
        pending.source = null;
        pending.prepare(runtime.worlds(), inputs.map(), source,
            () -> runtime.matches().pending() != pending || runtime.matches().cancellationRequested(),
            runtime.server(), prepared -> {
                runtime.locator().prepare(prepared.world().level(), inputs.config().locatorBarMode());
                var session = runtime.sessions().create(pending.matchId(), inputs.config(), inputs.roster(), pending.participants(),
                    inputs.connected(), inputs.names(), prepared, roster.roster(), roster.setup(), inputs.seed(), roster.publicRoster());
                for (var participant : session.players()) {
                    participant.setConnected(runtime.server().getPlayerList().getPlayer(participant.id()) != null);
                }
                return session;
            }, () -> runtime.server().getTickCount());
    }

    void participantConnected(UUID player) {
        var pending = runtime.matches().pending();
        if (pending == null || pending.initialization == null || pending.session().findPlayer(player) == null) return;
        pending.readiness.forget(player);
        pending.initialization.reinitialize(player);
        pending.updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.INITIALIZING_PARTICIPANTS), runtime.server().getTickCount());
    }

    void participantDisconnected(UUID player) {
        var pending = runtime.matches().pending();
        if (pending == null || pending.readiness == null) return;
        pending.readiness.forget(player);
    }

    public void clientReady(UUID playerId, UUID matchId, long token) {
        var pending = runtime.matches().pending();
        if (pending == null || pending.readiness == null || pending.initialization == null) return;
        var player = runtime.server().getPlayerList().getPlayer(playerId);
        pending.readiness.accept(playerId, matchId, token, pending.initialization.initialized(playerId), player != null,
            player != null && player.level() == pending.runtime().level(), pending.progress().stage() == MatchPreparationStage.WAITING_FOR_CLIENTS);
    }

    private void abortPreparation(PendingMatchStart pending, long tick, boolean cancelled) {
        finishStartOutcome(pending, cancelled ? StartupOutcome.CANCELLED : StartupOutcome.TIMED_OUT,
            cancelled ? null : new java.util.concurrent.TimeoutException());
        runtime.matches().abortStart(pending);
        pending.stopped = true;
        pending.cancelRosterPreparation();
        runtime.worlds().cancelMatchWorldCreation(pending.matchId());
        if (pending.runtime() != null) runtime.worlds().cancelPreparation(pending.runtime());
        // Cancelling the dependent future leaves the creation continuation available for late cleanup.
        pending.ready().cancel(false);
        RuntimeException cleanup = runtime.shutdown().cleanupFailedStart(
            pending.matchId(), pending.session(), pending.runtime(), tick, null);
        runtime.bookChanged().run();
        ports.output().ended(pending.matchId().value());
        String message = (cancelled ? "Map preparation cancelled" : "Map preparation timed out")
            + " during " + pending.progress().stage();
        if (cancelled) notifyInitiator(pending, net.minecraft.network.chat.Component.translatable(
            "command.veiled.match.preparation_cancelled", pending.progress().stage().name()));
        else reportStartFailure(pending, VeiledOperationException.translated("command.veiled.match.preparation_timeout",
            pending.progress().stage().name()));
        if (cleanup != null) net.methanium.veiled.Veiled.LOGGER.error(message, cleanup);
        else if (!cancelled) net.methanium.veiled.Veiled.LOGGER.error(message);
    }

    private void notifyInitiator(PendingMatchStart pending, net.minecraft.network.chat.Component message) {
        if (pending.initiatedBy == null) return;
        var player = runtime.server().getPlayerList().getPlayer(pending.initiatedBy);
        if (player != null) player.sendSystemMessage(message.copy().append(" ").append(
            net.minecraft.network.chat.Component.translatable("screen.veiled.setup.reopen")
                .withStyle(style -> style.withColor(net.minecraft.ChatFormatting.AQUA)
                    .withUnderlined(true).withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("/veiled match setup")))));
    }

    private static void finishStartOutcome(PendingMatchStart pending, StartupOutcome outcome, Throwable failure) {
        if (!pending.finishOutcome(outcome) || pending.trace == null) return;
        try {
            pending.trace.complete(outcome);
            if (failure != null && !(failure instanceof GameRuleException)) {
                var identity = pending.trace.identity();
                net.methanium.veiled.telemetry.TelemetryHub.reportFailure("server.startup.failure",
                    net.methanium.veiled.telemetry.CaptureOrigin.HANDLED_FAILURE,
                    Map.of("stage", pending.progress().stage().name(), "match_id", pending.matchId().value().toString(),
                        "operation_id", identity.operationId().toString()),
                    failure, new net.methanium.veiled.telemetry.TraceLink(identity.traceId(), identity.spanId(), identity.parentSpanId()));
            }
        } catch (RuntimeException | LinkageError failureDuringCapture) { net.methanium.veiled.telemetry.TelemetryHub.schemaRejected(); }
    }

    private void reportStartFailure(PendingMatchStart pending, Throwable failure) {
        var player = pending.initiatedBy == null ? null : runtime.server().getPlayerList().getPlayer(pending.initiatedBy);
        if (player != null) net.methanium.veiled.network.VeiledNetworking.sendFailure(player, "start_match",
            new net.methanium.veiled.server.diagnostic.OperationContext("error.veiled.operation.start_match", List.of()), failure);
        net.methanium.veiled.Veiled.LOGGER.error("Could not start match {} during {}", pending.matchId(), pending.progress().stage(), failure);
    }

    public GameStartCheck checkStart() { return checkStart(true); }

    private GameStartCheck checkStart(boolean includeRosterAnalysis) {
        if (runtime.matches().active() != null) throw new GameRuleException("WAITING_STATE_REQUIRED");
        WaitingRoster.Snapshot requested = ports.roster().requestedSnapshot();
        List<ValidationIssue> issues = new ArrayList<>();
        ports.roster().ensureParticipationEvidence();
        ports.roster().participationEvidenceIssues(requested.participants()).forEach(code -> issues.add(error(code, "players")));
        WaitingRoster.Snapshot roster = ports.roster().snapshot();
        List<UUID> participants = roster.participants();
        for (UUID participant : participants) {
            if (!roster.connectedParticipants().contains(participant)) issues.add(new ValidationIssue(
                IssueSeverity.WARNING, "player.roster.offline_explicit", "players",
                    List.of(roster.names().getOrDefault(participant, participant.toString()))));
        }
        if (runtime.shutdown().hasPendingCleanup()) issues.add(error("game.cleanup.pending", "runtime"));
        if (runtime.matches().pending() != null) issues.add(error("game.start.pending", "runtime"));
        if (ports.setup().configuration().uncertain()) {
            issues.add(error("game.setup.storage_uncertain", "config"));
        } else if (ports.setup().saving()) {
            issues.add(error("game.setup.saving", "config"));
        }
        if (ports.workspaces().previewPending()) issues.add(error("map.preview.pending", "runtime"));
        if (ports.workspaces().previewActive()) issues.add(error("map.preview.active", "runtime"));
        if (ports.workspaces().previewCleanup()) issues.add(error("map.preview.cleanup", "runtime"));
        if (!ConfigValidator.errors(ports.setup().configuration().waitingConfig()).isEmpty()) issues.add(error("game.config.invalid", "config"));
        MapDefinition map = ports.setup().configuration().waitingConfig().mapId() == null ? null : runtime.sources().matchMap(ports.setup().configuration().waitingConfig().mapId());
        if (map == null) issues.add(error("map.selection.missing", "mapId"));
        if (ports.workspaces().editorActive()) {
            issues.add(error("map.edit.active", "runtime"));
        }
        if (ports.workspaces().editorRegistered() && !ports.workspaces().editorActive()) {
            issues.add(error("map.edit.runtime_registered", "runtime"));
        }
        if (ports.workspaces().editorCleanup()) {
            issues.add(error("map.cleanup.pending", "runtime"));
        }
        if (ports.workspaces().editorPreparing()) {
            issues.add(error("map.edit.pending", "runtime"));
        }

        int playerCount = participants.size();
        RosterConfiguration rosterConfiguration = ports.setup().configuration().waitingConfig().roster().configuration();
        if (includeRosterAnalysis) {
            if (!ports.roster().roles().validateNextRoleAssignments().isEmpty())
                issues.add(error("game.admin_role_assignments.invalid", "adminRoleAssignments"));
            ports.setup().configuration().validateRosterConfiguration(rosterConfiguration, playerCount).issues().forEach(issue ->
                issues.add(new ValidationIssue(IssueSeverity.ERROR, issue.code(), "roster", issue.arguments())));
            ports.setup().configuration().roleSynergyIssues(rosterConfiguration, playerCount).forEach(warning ->
                issues.add(new ValidationIssue(IssueSeverity.WARNING, warning.code(), "roster", warning.arguments())));
        }
        var waitingRoster = ports.setup().configuration().waitingConfig().roster();
        if (waitingRoster.automaticallyAdapt() && waitingRoster.sourcePresetId() != null) {
            var preset = ports.roster().content().presets().get(waitingRoster.sourcePresetId());
            if (preset == null || !preset.supports(playerCount)) issues.add(new ValidationIssue(
                IssueSeverity.ERROR, "roster.preset.unsupported", "presetId",
                List.of(waitingRoster.sourcePresetId(), Integer.toString(playerCount))));
        }
        if (map != null && map.kind() != net.methanium.veiled.map.model.MapKind.MATCH) {
            issues.add(error("map.kind.match_required", "mapId"));
        } else if (map != null) {
            issues.addAll(MatchBoundaryAdmission.issues(runtime.server(), map, participants));
            issues.addAll(ports.setup().configuration().matchMapIssues(map, playerCount));
            GameConfig effective = net.methanium.veiled.config.model.GameConfigResolver.resolve(map.gameDefaults(),
                ports.setup().configuration().waitingConfig().gameOverrides());
            var configIssues = net.methanium.veiled.config.validation.GameConfigValidator.issues(effective);
            configIssues.forEach(issue -> issues.add(new ValidationIssue(IssueSeverity.ERROR, "game_config." + issue.code(),
                issue.settingId(), issue.arguments())));
            var matchConfigIssues = net.methanium.veiled.config.validation.MatchGameConfigValidator.issues(
                effective, rosterConfiguration, playerCount);
            matchConfigIssues.forEach(issue -> issues.add(
                new ValidationIssue(IssueSeverity.ERROR, "game_config." + issue.code(),
                    issue.settingId(), issue.arguments())));
            if (includeRosterAnalysis && configIssues.isEmpty() && matchConfigIssues.stream().noneMatch(issue -> issue.code().startsWith("hitman_"))) {
                issues.addAll(hitmanContractIssues(rosterConfiguration, playerCount, effective));
            }
        }
        return new GameStartCheck(participants, roster.connectedParticipants(), roster.names(), issues);
    }

    /*
     * A public Hitman contract is generated whenever Hitman is possible, so the
     * configured contract length must fit every legal public roster scenario,
     * not just the largest one.
     */
    private List<ValidationIssue> hitmanContractIssues(RosterConfiguration rosterConfiguration,
            int playerCount, GameConfig effectiveConfig) {
        if (!rosterConfiguration.possibleRoleIds().contains("hitman")
                || !ConfigValidator.errors(ports.setup().configuration().waitingConfig()).isEmpty()) {
            return List.of();
        }
        int contractLength = net.methanium.veiled.game.session.state.MatchParameters
            .snapshot(effectiveConfig, rosterConfiguration).roleRules()
            .get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH);
        int minimumEligible = ports.setup().configuration().minimumHitmanEligibleSlots(rosterConfiguration, playerCount);
        if (contractLength > minimumEligible) {
            return List.of(new ValidationIssue(IssueSeverity.ERROR, "game.hitman.contract_too_large", "hitmanTargetListLength",
                List.of(Integer.toString(contractLength), Integer.toString(minimumEligible))));
        }
        return List.of();
    }

    public List<String> startErrors() {
        return checkStart().issues().stream().filter(issue -> issue.severity() == IssueSeverity.ERROR)
            .map(ValidationIssue::diagnostic).toList();
    }

    static ValidationIssue error(String code, String path) {
        return new ValidationIssue(IssueSeverity.ERROR, code, path);
    }
}
