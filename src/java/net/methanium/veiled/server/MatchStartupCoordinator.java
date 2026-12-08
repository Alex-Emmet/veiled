package net.methanium.veiled.server;

import net.methanium.veiled.infrastructure.world.storage.IoProgress;
import net.methanium.veiled.server.match.MatchActivationPublication;

import java.util.UUID;
import net.methanium.veiled.server.match.MatchBoundaryAdmission;
import net.methanium.veiled.server.match.MatchRosterPreparation;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.server.setup.WaitingRoster;
import net.methanium.veiled.server.setup.PublicRosterPreparation;
import net.methanium.veiled.server.setup.MatchStartRosterValidation;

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
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;
import net.methanium.veiled.network.atmosphere.ShaderAtmospherePayload;
import net.methanium.veiled.server.lifecycle.PendingStartStage;
import net.methanium.veiled.server.lifecycle.PendingStartStage.*;
import net.methanium.veiled.server.lifecycle.ActiveMatch;
import net.methanium.veiled.server.lifecycle.MatchStartParticipants;
import net.minecraft.server.level.ServerPlayer;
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
        private final net.methanium.veiled.infrastructure.world.preparation.PreparationProgressMailbox reportedProgress =
            new net.methanium.veiled.infrastructure.world.preparation.PreparationProgressMailbox();
        private final java.util.Map<String, Long> completedWork = new java.util.HashMap<>();
        private final java.util.function.LongSupplier clock;
        private long lastUsefulProgressNanos;
        private StartupTrace trace;
        private StartupOutcome terminalOutcome;
        private PendingStartStage stage = Idle.NEW;
        private CompletableFuture<ShaderAtmospherePayload> atmosphere;
        private StartInputs inputs;
        private ResolvedMatchSource source;
        private PublishedMatchSource publication;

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
            lastUsefulProgressNanos = clock.getAsLong();
            trace = new StartupTrace(PerformanceRegistry.shared, matchId.value(), 0, 0);
        }
        void updateProgress(MatchPreparationProgress value, long tick) {
            if (stage instanceof Cancelling || stage == Idle.RELEASED) return;
            if (value.stage() != progress.stage()) {
                lastUsefulProgressNanos = clock.getAsLong();
                if (trace != null) {
                    trace.finish(traceStage(progress.stage()));
                    trace.begin(traceStage(value.stage()));
                }
            }
            String workKey = value.stage() + "/" + value.unit()
                + (value.unit() == IoProgress.Unit.NONE ? "" : "/" + value.detail());
            long previousWork = completedWork.getOrDefault(workKey, 0L);
            if (value.stage() != MatchPreparationStage.WAITING_FOR_CLIENTS && value.completed() > previousWork) {
                completedWork.put(workKey, value.completed());
                lastUsefulProgressNanos = clock.getAsLong();
            }
            if (progress.waitingForResources() && !value.waitingForResources()) lastUsefulProgressNanos = clock.getAsLong();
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

        void drainProgress(long tick) {
            var update = reportedProgress.drain();
            if (update != null && progress.stage().ordinal() <= update.stage().ordinal()) {
                updateProgress(update, tick);
            }
        }

        boolean timedOut(long millis) {
            if (progress.waitingForResources()) return false;
            return clock.getAsLong() - lastUsefulProgressNanos >= java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(millis);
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
        public GameSession session() { return stage.session(); }
        public RuntimeMap runtime() { return stage.runtime(); }
        CompletableFuture<?> ready() { return stage.ready(); }

        void prepare(MatchWorlds worlds, MapDefinition map,
                java.util.function.BooleanSupplier cancelled, java.util.concurrent.Executor executor,
                java.util.function.Function<PreparedMatchRuntime, GameSession> createSession) {
            prepare(worlds, map, null, cancelled, executor, createSession, () -> 0);
        }

        void prepare(MatchWorlds worlds, MapDefinition map, ResolvedMatchSource source,
                java.util.function.BooleanSupplier cancelled, java.util.concurrent.Executor executor,
                java.util.function.Function<PreparedMatchRuntime, GameSession> createSession,
                java.util.function.LongSupplier currentTick) {
            var creation = publication != null ? worlds.openMatchWorld(publication, matchId, reportedProgress::report)
                : source == null ? worlds.openMatchWorld(map, matchId, reportedProgress::report)
                    : worlds.openMatchWorld(source, matchId, reportedProgress::report);
            var opening = new OpeningRuntime(creation, worlds, new CompletableFuture<>());
            stage = opening;
            creation.result().thenComposeAsync(ignored -> {
                if (stage != opening) return CompletableFuture.<PreparedMatchRuntime>completedFuture(null);
                if (cancelled.getAsBoolean()) {
                    creation.cancel();
                    return CompletableFuture.<PreparedMatchRuntime>completedFuture(null);
                }
                var preparing = new PreparingRuntime(opening, creation.take());
                stage = preparing;
                updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.LOADING_CHUNKS), currentTick.getAsLong());
                return worlds.prepareMatchWorld(preparing.runtime(), reportedProgress::report);
            }, executor).thenAcceptAsync(result -> {
                if (result == null || !(stage instanceof PreparingRuntime preparing)
                        || preparing.opening() != opening || cancelled.getAsBoolean()) return;
                var constructing = new ConstructingSession(preparing, result);
                stage = constructing;
                updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.PREPARING_SESSION), currentTick.getAsLong());
                try (var scope = PerformanceTimer.start(PerformanceStage.SESSION_CREATE)) {
                    var session = createSession.apply(result);
                    if (session != null) stage = new PreparingSession(constructing, session, new MatchStartParticipants());
                }
            }, executor).whenComplete((ignored, failure) -> {
                if (failure == null) opening.ready().complete(null);
                else opening.ready().completeExceptionally(failure);
            });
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
            MatchShutdownCoordinator shutdown, MatchActivationPublication.Output output) {}
    private final Runtime runtime;
    private MatchActivationPublication activationPublication;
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
            pending.atmosphere = runtime.output().prepareAtmosphere().get();
            pending.source = runtime.sources().retainMatchSource();
            pending.publication = runtime.sources().publishedMatchSource(map);
            var preparation = new MatchRosterPreparation(ports.roster().content(), rosterConfiguration, parameters,
                participants, pending.rolePins.roleIds(), seed);
            var work = ports.setup().configuration().preparePublicRoster(startConfig, participants, pending.rolePins);
            pending.stage = new PreparingPublicRoster(work, preparation);
        } catch (RuntimeException failure) {
            finishStartOutcome(pending, StartupOutcome.FAILED, failure);
            RuntimeException cleanupFailure = releaseFailedStart(pending, runtime.server().getTickCount());
            if (cleanupFailure != null) failure.addSuppressed(cleanupFailure);
            throw failure;
        }
    }

    void finishPendingMatchStart(long tick) {
        publishActivation(tick);
        PendingMatchStart pending = runtime.matches().pending();
        if (pending == null) return;
        if (!runtime.matches().cancellationRequested()) pending.drainProgress(tick);
        var stall = runtime.worlds().preparationTimeouts().stallMillis(pending.progress().stage());
        if (runtime.matches().cancellationRequested() || stall.isPresent() && pending.timedOut(stall.getAsLong())) {
            abortPreparation(pending, tick, runtime.matches().cancellationRequested());
            return;
        }
        var ready = pending.ready();
        if (ready == null || !ready.isDone()) return;
        StartupOutcome committed;
        try {
            ready.getNow(null);
            if (pending.stage instanceof PreparingPublicRoster roster) {
                requireCurrentStartInputs(pending);
                var publicRoster = roster.work().completion().getNow(null);
                pending.stage = new PreparingRoster(roster.preparation().submit(publicRoster));
                roster.work().close();
                return;
            }
            if (pending.stage instanceof PreparingRoster roster) {
                if (roster.work().workerFinished().isDone()) {
                    createPreparedWorld(pending, roster.work().completion().getNow(null), tick);
                }
                return;
            }
            if (!(pending.stage instanceof PreparingSession preparingSession)) {
                throw new IllegalStateException("Prepared match session is missing");
            }
            var prepared = preparingSession.resources().prepared();
            var participantPreparation = preparingSession.participants();
            var session = preparingSession.session();
            if (prepared.phaseChunksReady().isCompletedExceptionally()) prepared.phaseChunksReady().join();
            requireCurrentPublication(pending);
            var initializing = participantPreparation.initializing();
            if (initializing == null) {
                if (session.players().stream().anyMatch(player -> !runtime.eligible().test(player.id())))
                    throw new IllegalStateException("Match eligibility changed during preparation");
                if (!runtime.voice().handoffReady(pending.participants())) {
                    pending.updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.HANDING_OFF_VOICE),tick);
                    return;
                }
                if (participantPreparation.rulesPending()) {
                    // Claim the roster before any teleport. Pending sessions publish no audible pairs.
                    var routing = net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(runtime.server());
                    for (var participant : session.players()) {
                        var player = runtime.server().getPlayerList().getPlayer(participant.id());
                        if (player != null) {
                            runtime.scenes().leave(player);
                            routing.attach(player, player.getUUID(), prepared.acoustics().contextId(),
                                net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Status.PENDING,
                                net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Role.PARTICIPANT);
                        }
                    }
                    session.prepareRules();
                    participantPreparation.rulesPrepared();
                }
                if (!session.journal().ready().isDone()) return;
                session.journal().ready().join();
                initializing = participantPreparation.initialize(session);
                pending.updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.INITIALIZING_PARTICIPANTS), tick);
            }
            var limits = runtime.worlds().preparationLimits();
            var boundaryIssues = MatchBoundaryAdmission.issues(runtime.server(), prepared.world().definition(), pending.participants());
            if (!boundaryIssues.isEmpty()) throw VeiledOperationException.validation("error.veiled.match.start_blocked", boundaryIssues);
            var initialization = initializing.players();
            if (!initialization.step(limits.participantsPerTick(), limits.participantNanosPerTick())) {
                pending.updateProgress(new MatchPreparationProgress(MatchPreparationStage.INITIALIZING_PARTICIPANTS,
                    initialization.completed(), session.players().size(), ""), tick);
                return;
            }
            if (!prepared.phaseChunksReady().isDone()) return;
            prepared.phaseChunksReady().join();
            var portals = participantPreparation.preparePortals(session, prepared, runtime.worlds());
            if (!portals.step()) {
                pending.updateProgress(new MatchPreparationProgress(MatchPreparationStage.VALIDATING_PORTALS,
                    portals.completed(), portals.total(), "portal-preparation"), tick);
                return;
            }
            pending.updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.WAITING_FOR_CLIENTS), tick);
            var players = prepared.world().level().players().stream()
                .filter(player -> session.findPlayer(player.getUUID()) != null).toList();
            if (!prepared.acoustics().preparePlayerGeometry(players)) return;

            session.positionController().tick(tick);
            // Publish before waiting: readiness names a boundary revision the client must accept first.
            var boundaries = net.methanium.veiled.server.ServerRuntime.get(runtime.server()).boundaries();
            boundaries.refreshAll();
            var readiness = portals.synchronizeClients(runtime.server(), boundaries);
            int required = readiness.required(), received = readiness.received();
            pending.updateProgress(new MatchPreparationProgress(MatchPreparationStage.WAITING_FOR_CLIENTS, received, required, ""), tick);
            if (received < required) return;
            if (!prepared.phaseChunksReady().isDone()) return;
            prepared.phaseChunksReady().join();
            if (pending.publication != null && !participantPreparation.verifyPublication(
                    () -> runtime.worlds().verifyPublishedMatch(prepared.world(), pending.publication))) return;
            if (runtime.matches().pending() != pending || !pending.atmosphere.isDone()) return;
            var preparedAtmosphere = pending.atmosphere.join();
            runtime.shutdown().requireNoTermination();
            runtime.shutdown().finishRetryFailures = 0;
            runtime.shutdown().finishRetryNotBeforeTick = 0;
            if (!participantPreparation.committing()) {
                pending.trace.finish(PerformanceStage.CLIENT_READINESS);
                pending.trace.begin(PerformanceStage.MATCH_ACTIVATE);
                runtime.matches().beginActivation(pending, new ActiveMatch(session, prepared,
                    portals.access(), portals.states()));
                participantPreparation.beginCommit();
                if (session.host() instanceof net.methanium.veiled.server.match.MinecraftMatchHost host)
                    host.installPortalPreparation(portals);
                try (var ignored = PerformanceTimer.start(PerformanceStage.MATCH_ACTIVATE)) { session.prepareActivation(); }
                return;
            }
            List<ServerPlayer> roomPlayers = new ArrayList<>();
            for (var id : pending.participants()) {
                var player = runtime.server().getPlayerList().getPlayer(id);
                if (player != null && initialization.initialized(id) && player.level() == prepared.world().level())
                    roomPlayers.add(player);
            }
            portals.adopt();
            runtime.worlds().activatePreparedRuntime(prepared.world());
            for (var player : roomPlayers) player.setNoGravity(false);
            runtime.matches().requireCurrentActivation(pending);
            session.requireActivationCommit();
            for (var player : roomPlayers)
                runtime.room().installActiveConnection(player.getUUID(), player, pending.matchId().value());
            session.commitActivation(tick);
            boolean terminal = session.finished() || session.phase() == MatchPhase.GAME_END;
            var publication = new MatchActivationPublication(runtime.output(), session, Set.copyOf(pending.participants()),
                pending.rolePins, preparedAtmosphere, runtime.voice()::refresh, terminal);
            runtime.matches().activationSucceeded(pending);
            activationPublication = publication;
            committed = terminal ? StartupOutcome.CANCELLED : StartupOutcome.COMPLETED;
        } catch (RuntimeException failure) {
            finishStartOutcome(pending, StartupOutcome.FAILED, failure);
            RuntimeException cleanup = releaseFailedStart(pending, tick);
            if (cleanup != null && cleanup != failure) failure.addSuppressed(cleanup);
            runtime.output().bookChanged().run();
            ports.output().ended(pending.matchId().value());
            reportStartFailure(pending, failure);
            return;
        }
        finishStartOutcome(pending, committed, null);
        publishActivation(tick);
    }

    private void publishActivation(long tick) {
        if (activationPublication != null && activationPublication.advance(runtime.matches().active(), tick)) activationPublication = null;
    }

    private void requireCurrentStartInputs(PendingMatchStart pending) {
        var inputs = pending.inputs;
        if (ports.setup().configuration().waitingConfigRevision() != inputs.setupRevision()
                || ports.roster().roles().revision() != pending.rolePins.revision()
                || !inputs.map().equals(runtime.sources().matchMap(inputs.map().id()))
                || !ports.roster().snapshot().participants().equals(pending.participants)
                || !ports.roster().participationEvidenceIssues(pending.participants).isEmpty()) {
            throw new GameRuleException("CONFIGURATION_STALE");
        }
    }

    private void requireCurrentPublication(PendingMatchStart pending) {
        var captured = pending.publication;
        if (captured == null) return;
        var map = pending.inputs.map();
        var selected = runtime.sources().matchMap(map.id());
        var current = map.equals(selected) ? runtime.sources().publishedMatchSource(selected) : null;
        if (current == null || !captured.publicationId().equals(current.publicationId())
                || !captured.sourceMap().equals(current.sourceMap()) || captured.repository() != current.repository()) {
            throw new GameRuleException("CONFIGURATION_STALE");
        }
    }

    private void createPreparedWorld(PendingMatchStart pending, MatchRosterPreparation.Prepared roster, long tick) {
        requireCurrentStartInputs(pending);
        var inputs = pending.inputs;
        ports.setup().configuration().usePreparedMatchReference(pending.matchId(), roster.publicSynergy());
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
                requireCurrentPublication(pending);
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
        var preparation = pending == null ? null : pending.stage.participants();
        var participants = preparation == null ? null : preparation.initializing();
        if (participants == null || pending.session().findPlayer(player) == null) return;
        participants.clients().forget(player);
        participants.players().reinitialize(player);
        pending.updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.INITIALIZING_PARTICIPANTS), runtime.server().getTickCount());
    }

    void participantDisconnected(UUID player) {
        var pending = runtime.matches().pending();
        if (pending == null) return;
        var preparation = pending.stage.participants();
        if (preparation != null && preparation.initializing() != null) preparation.initializing().clients().forget(player);
    }

    public void clientReady(ServerPlayer player, net.methanium.veiled.network.payload.match.MatchClientReadyPayload receipt) {
        if (runtime.server().getPlayerList().getPlayer(player.getUUID()) != player) return;
        var pending = runtime.matches().pending();
        if (pending == null) {
            var active = runtime.matches().active();
            if (active != null && active.session().host() instanceof net.methanium.veiled.server.match.MinecraftMatchHost host)
                host.acceptPortalReadiness(player, receipt);
            return;
        }
        var preparation = pending.stage.participants();
        var portals = preparation == null ? null : preparation.portals();
        if (!pending.matchId().value().equals(receipt.matchId()) || portals == null
                || !preparation.initializing().players().initialized(player.getUUID())
                || pending.progress().stage() != MatchPreparationStage.WAITING_FOR_CLIENTS) return;
        portals.acceptClient(player, receipt, ServerRuntime.get(runtime.server()).boundaries());
    }

    private void abortPreparation(PendingMatchStart pending, long tick, boolean cancelled) {
        finishStartOutcome(pending, cancelled ? StartupOutcome.CANCELLED : StartupOutcome.TIMED_OUT,
            cancelled ? null : new java.util.concurrent.TimeoutException());
        RuntimeException cleanup = releaseFailedStart(pending, tick);
        runtime.output().bookChanged().run();
        ports.output().ended(pending.matchId().value());
        String message = (cancelled ? "Map preparation cancelled" : "Map preparation timed out")
            + " during " + pending.progress().stage();
        if (cancelled) runtime.room().notifyStartCancelled(pending.initiatedBy, pending.progress().stage().name());
        else reportStartFailure(pending, VeiledOperationException.translated("command.veiled.match.preparation_timeout",
            pending.progress().stage().name()));
        if (cleanup != null) net.methanium.veiled.Veiled.LOGGER.error(message, cleanup);
        else if (!cancelled) net.methanium.veiled.Veiled.LOGGER.error(message);
    }

    private RuntimeException releaseFailedStart(PendingMatchStart pending, long tick) {
        var failedActive = runtime.matches().abortStart(pending);
        var cancelling = new Cancelling(pending.stage, failedActive);
        pending.stage = cancelling;

        var previous = cancelling.previous();
        var opening = previous.opening();
        if (opening != null) opening.ready().cancel(false);
        var runtimeMap = previous.runtime();
        var participants = previous.participants();
        RuntimeException cancellationFailure = null;
        try {
            if (pending.atmosphere != null) pending.atmosphere.cancel(false);
            previous.cancelRoster();
            if (pending.source != null) {
                runtime.sources().releaseAbortedMatchSource(pending.source);
                pending.source = null;
            }
            if (participants != null) participants.close();
        } catch (RuntimeException failure) {
            cancellationFailure = failure;
        }
        try {
            if (runtimeMap != null) opening.worlds().cancelPreparation(runtimeMap);
        } catch (RuntimeException failure) {
            cancellationFailure = MatchShutdownCoordinator.appendFailure(cancellationFailure, failure);
        }
        var cleanupFailure = runtime.shutdown().cleanupFailedStart(
            pending.matchId(), previous.session(), runtimeMap, tick, cancelling.activation(),
            opening == null ? null : opening.creation(), previous.preparationFinished());
        pending.stage = Idle.RELEASED;
        return cancellationFailure == cleanupFailure ? cleanupFailure : MatchShutdownCoordinator.appendFailure(cancellationFailure, cleanupFailure);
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
        if (runtime.shutdown().blocksNewMatch()) issues.add(error("game.cleanup.pending", "runtime"));
        if (!runtime.shutdown().detachedCleanupCapacityAvailable()) issues.add(error("game.cleanup.capacity", "runtime"));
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
        String mapId = ports.setup().configuration().waitingConfig().mapId();
        MapDefinition map = mapId == null ? null : runtime.sources().matchMap(mapId);
        if (map == null) issues.add(runtime.sources().unavailablePublicationIssue(mapId)
            .orElseGet(() -> error("map.selection.missing", "mapId")));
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
        PublicRosterPreparation.Ready prepared = null;
        if (includeRosterAnalysis) {
            prepared = MatchStartRosterValidation.collectIssues(ports.setup().configuration().waitingPublicRoster(), issues);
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
            issues.addAll(ports.setup().configuration().matchStartMapIssues(map, playerCount, rosterConfiguration, prepared));
        }
        return new GameStartCheck(participants, roster.connectedParticipants(), roster.names(), issues);
    }

    public List<String> startErrors() {
        return checkStart().issues().stream().filter(issue -> issue.severity() == IssueSeverity.ERROR)
            .map(ValidationIssue::diagnostic).toList();
    }

    static ValidationIssue error(String code, String path) {
        return new ValidationIssue(IssueSeverity.ERROR, code, path);
    }
}
