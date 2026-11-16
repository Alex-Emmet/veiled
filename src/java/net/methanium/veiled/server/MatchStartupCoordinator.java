package net.methanium.veiled.server;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import net.methanium.veiled.config.ConfigValidator;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.world.PreparedMatchRuntime;
import net.methanium.veiled.world.WorldHost;
import net.methanium.veiled.world.MatchPreparationProgress;
import net.methanium.veiled.world.MatchPreparationStage;
import net.methanium.veiled.debug.performance.*;


final class MatchStartupCoordinator {
    private final GameManager manager;
    ActiveMatch activeMatch;
    PendingMatchStart pendingMatchStart;
    boolean cancelPendingMatchStart;
    record ActiveMatch(GameSession session, PreparedMatchRuntime runtime,
            net.methanium.veiled.acoustic.access.MatchPortalAccessService portalAccess,
            net.methanium.veiled.acoustic.access.MatchPortalStateController portalStates) {
        ActiveMatch(GameSession session, PreparedMatchRuntime runtime) { this(session, runtime, null, null); }
        RuntimeMap runtimeMap() { return runtime.world(); }
    }
    static final class PendingMatchStart {
        private final MatchId matchId;
        private final UUID initiatedBy;
        private MatchPreparationProgress progress = MatchPreparationProgress.stage(MatchPreparationStage.CREATING_RUNTIME);
        private final java.util.function.LongSupplier clock;
        private long stageStartedNanos;
        private StartupTrace trace;
        private ParticipantInitializationQueue initialization;
        private boolean rulesPrepared;
        private ClientReadinessTracker readiness;
        private boolean stopped;
        private GameSession session;
        private RuntimeMap runtime;
        private PreparedMatchRuntime prepared;
        private CompletableFuture<Void> ready;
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
        MatchPreparationProgress progress() { return progress; }
        boolean timedOut(long millis) {
            return clock.getAsLong() - stageStartedNanos >= java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(millis);
        }
        private static PerformanceStage traceStage(MatchPreparationStage stage) {
            return switch (stage) {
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

        void prepare(WorldHost worlds, MapDefinition map,
                java.util.function.BooleanSupplier cancelled, java.util.concurrent.Executor executor,
                java.util.function.Function<PreparedMatchRuntime, GameSession> createSession) {
            prepare(worlds, map, cancelled, executor, createSession, () -> 0);
        }

        void prepare(WorldHost worlds, MapDefinition map,
                java.util.function.BooleanSupplier cancelled, java.util.concurrent.Executor executor,
                java.util.function.Function<PreparedMatchRuntime, GameSession> createSession,
                java.util.function.LongSupplier currentTick) {
            prepare(worlds, map, null, cancelled, executor, createSession, currentTick);
        }

        void prepare(WorldHost worlds, MapDefinition map, net.methanium.veiled.world.ResolvedMatchSource source,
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

    MatchStartupCoordinator(GameManager manager) { this.manager = manager; }

    void startGame() { startGame(null); }

    void startGame(UUID initiatedBy) {
        if (manager.mapStorage.busy()) throw new IllegalStateException("Map storage is busy");
        manager.requireWaiting();
        if (manager.configuration.saving() || manager.hostedMaps != null && manager.hostedMaps.startBlocked()) throw VeiledOperationException.translated("error.veiled.setup.saving");
        GameStartCheck check = checkStart();
        if (!check.ready()) {
            throw VeiledOperationException.validation("error.veiled.match.start_blocked", check.issues());
        }
        manager.connections.resetHands();
        List<UUID> participants = List.copyOf(check.players());
        Set<UUID> connectedParticipants = Set.copyOf(check.connectedPlayers());
        Map<UUID, String> participantNames = Map.copyOf(check.playerNames());
        long rosterStarted = System.nanoTime();
        var startConfig = manager.configuration.waitingConfig();
        RosterConfiguration rosterConfiguration = startConfig.roster().configuration();
        long matchSeed = new java.util.SplittableRandom().nextLong();
        MapDefinition map = manager.requireMatchMap(startConfig.mapId());
        GameConfig effectiveConfig = manager.configuration.resolveGameConfig(map, startConfig.gameOverrides());
        var parameters = net.methanium.veiled.game.MatchParameters.snapshot(effectiveConfig, rosterConfiguration);
        boolean hitmanPossible = rosterConfiguration.possibleRoleIds().contains("hitman");
        boolean publicHitmanContract = parameters.roleRules().get(
            net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_PUBLIC_TARGET_LIST);
        int hitmanTargetCount = parameters.roleRules().get(
            net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH);
        var samplingRules = new net.methanium.veiled.game.role.RosterSamplingRules(roster -> {
            if (!hitmanPossible || (!publicHitmanContract && !roster.containsRole("hitman"))) return true;
            return net.methanium.veiled.game.core.CoreNextRoleParameters.hitmanEligibleRoles(roster).size()
                >= hitmanTargetCount;
        }, "hitman:" + hitmanPossible + ":" + publicHitmanContract + ":" + hitmanTargetCount);
        var rolePins = manager.nextMatchRoles.snapshot();
        RoleRoster preparedRoster = manager.rosterAllocator.allocate(
            participants, rosterConfiguration, rolePins.roleIds(), samplingRules,
            new java.util.Random(net.methanium.veiled.game.RandomDomain.ROSTER.seed(matchSeed)));
        var setupPlan = net.methanium.veiled.game.core.CoreNextRoleSetup.planForRoster(rosterConfiguration,
            parameters, manager.content, preparedRoster, matchSeed);
        List<String> rosterErrors = net.methanium.veiled.game.role.RosterPreflight.validateAssignments(
            rosterConfiguration, preparedRoster, manager.content, participants, rolePins.roleIds());
        if (!rosterErrors.isEmpty()) throw new IllegalStateException("RosterPlanner produced an invalid roster: " + rosterErrors);
        // Selected-roster findings stay in server diagnostics, never in public setup views.
        for (var warning : manager.roleSynergyValidator.analyzeSelected(preparedRoster, rosterConfiguration, parameters.roleRules())) {
            net.methanium.veiled.Veiled.LOGGER.info("Starting roster compatibility: {} {}", warning.code(), warning.arguments());
        }
        if (rosterConfiguration.possibleRoleIds().contains("hitman")
                && parameters.roleRules().get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH)
                    > preparedRoster.actualCounts().villagers() + preparedRoster.actualCounts().burdeners()) {
            throw new IllegalStateException(
                "Preflight accepted a Hitman contract that the allocated roster cannot satisfy");
        }
        manager.performance().record(PerformanceStage.ROSTER_PREPARE, System.nanoTime() - rosterStarted);
        MatchId matchId = MatchId.create();
        PendingMatchStart pending = new PendingMatchStart(matchId, initiatedBy, manager.server.getTickCount());
        pending.participants = participants;
        pending.rolePins = rolePins;
        pending.trace = new StartupTrace(manager.performance(), matchId.value(), map.revision(), participants.size());
        pending.trace.begin(PerformanceStage.RUNTIME_CREATE);
        cancelPendingMatchStart = false;
        pendingMatchStart = pending;
        manager.roomPresence.consumeReadiness();
        manager.waitingVoice.refresh();
        try {
            pending.prepare(manager.worldHost, map, manager.retainMatchSource(), () -> cancelPendingMatchStart, manager.server, prepared -> {
                manager.locatorPolicy.prepare(prepared.world().level(), effectiveConfig.locatorBarMode());
                var session = manager.sessions.create(matchId, effectiveConfig, rosterConfiguration,
                    participants, connectedParticipants, participantNames, prepared, preparedRoster, setupPlan, matchSeed);
                for (var participant : session.players()) {
                    participant.setConnected(manager.server.getPlayerList().getPlayer(participant.id()) != null);
                }
                return session;
            }, () -> manager.server.getTickCount());
        } catch (RuntimeException failure) {
            pending.trace.complete(false);
            pendingMatchStart = null;
            RuntimeException cleanupFailure = manager.shutdown.cleanupFailedStart(
                matchId, pending.session(), pending.runtime(), manager.server.getTickCount(), null);
            if (cleanupFailure != null) failure.addSuppressed(cleanupFailure);
            throw failure;
        }
    }

    void finishPendingMatchStart(long tick) {
        PendingMatchStart pending = pendingMatchStart;
        if (pending == null) return;
        long limit = manager.worldHost.preparationTimeouts().forStage(pending.progress().stage());
        if (cancelPendingMatchStart || pending.timedOut(limit)) {
            abortPreparation(pending, tick, cancelPendingMatchStart);
            return;
        }
        if (!pending.ready().isDone()) return;
        try {
            pending.ready().join();
            if (pending.prepared.phaseChunksReady().isCompletedExceptionally()) pending.prepared.phaseChunksReady().join();
            if (pending.initialization == null) {
                if (pending.session().players().stream().anyMatch(player -> !manager.eligibleForNextMatch(player.id())))
                    throw new IllegalStateException("Match eligibility changed during preparation");
                if (!manager.waitingVoice.handoffReady(pending.participants())) {
                    pending.updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.HANDING_OFF_VOICE),tick);
                    return;
                }
                if (!pending.rulesPrepared) {
                // Claim the roster before any teleport. Pending sessions publish no audible pairs.
                var routing = net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(manager.server);
                for (var participant : pending.session().players()) {
                    var player = manager.server.getPlayerList().getPlayer(participant.id());
                    if (player != null) {
                        manager.leaveScene(player);
                        routing.attach(player, player.getUUID(), pending.prepared.acoustics().contextId(),
                        net.methanium.veiled.voice.SpatialVoiceSnapshot.Status.PENDING,
                        net.methanium.veiled.voice.SpatialVoiceSnapshot.Role.PARTICIPANT);
                    }
                }
                pending.session().prepareRules();
                pending.rulesPrepared = true;
                }
                if (!pending.session().journal().ready().isDone()) return;
                pending.session().journal().ready().join();
                pending.readiness = new ClientReadinessTracker(pending.matchId().value(),
                    pending.session().players().stream().map(net.methanium.veiled.game.player.GamePlayer::id).toList());
                pending.initialization = new ParticipantInitializationQueue(
                    pending.session().playersBySeat().stream().map(net.methanium.veiled.game.player.GamePlayer::id).toList(),
                    pending.session()::initializeParticipant);
                pending.updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.INITIALIZING_PARTICIPANTS), tick);
            }
            var limits = manager.worldHost.preparationLimits();
            if (!pending.initialization.step(limits.participantsPerTick(), limits.participantNanosPerTick())) {
                pending.updateProgress(new MatchPreparationProgress(MatchPreparationStage.INITIALIZING_PARTICIPANTS,
                    pending.initialization.completed(), pending.session().players().size(), ""), tick);
                return;
            }
            pending.updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.WAITING_FOR_CLIENTS), tick);
            pending.session().positionController().tick(tick);
            int required = 0, received = 0;
            for (var participant : pending.session().players()) {
                var player = manager.server.getPlayerList().getPlayer(participant.id());
                participant.setConnected(player != null);
                if (player == null) continue; // Offline roster members retain roles and may rejoin the active match.
                required++;
                if (pending.readiness.acknowledged(participant.id()) && player.level() == pending.runtime().level()) { received++; continue; }
                if (pending.readiness.acknowledged(participant.id())) pending.readiness.forget(participant.id());
                if (pending.readiness.token(participant.id()) == null) {
                    long token = pending.readiness.request(participant.id());
                    var house = pending.session().slot(participant).house();
                    net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
                        new net.methanium.veiled.network.payload.match.MatchClientLoadingPayload(pending.matchId().value(),
                            pending.runtime().level().dimension().identifier().toString(),
                            net.minecraft.util.Mth.floor(house.x()) >> 4, net.minecraft.util.Mth.floor(house.z()) >> 4, token));
                }
            }
            pending.updateProgress(new MatchPreparationProgress(MatchPreparationStage.WAITING_FOR_CLIENTS, received, required, ""), tick);
            if (received < required) return;
            if (!pending.prepared.phaseChunksReady().isDone()) return;
            pending.prepared.phaseChunksReady().join();
            manager.shutdown.requireNoTermination();
            manager.shutdown.finishRetryFailures = 0;
            manager.shutdown.finishRetryNotBeforeTick = 0;
            pending.trace.finish(PerformanceStage.CLIENT_READINESS);
            pending.trace.begin(PerformanceStage.MATCH_ACTIVATE);
            var access = new net.methanium.veiled.acoustic.access.MatchPortalAccessService(
                pending.session(), pending.prepared.acoustics().topology(), pending.runtime().level());
            var states = new net.methanium.veiled.acoustic.access.MatchPortalStateController(
                pending.runtime().level(), pending.prepared.acoustics().topology(), access.ownership(),
                Set.copyOf(pending.prepared.positions().houseRooms().values()));
            activeMatch = new ActiveMatch(pending.session(), pending.prepared, access, states);
            try (var ignored = PerformanceTimer.start(PerformanceStage.MATCH_ACTIVATE)) { pending.session().activate(); }
            states.synchronize(pending.session().phase());
            access.synchronize(states, pending.session().phase());
            manager.worldHost.activatePreparedRuntime(pending.runtime());
            for (var id : pending.participants()) {
                var player = manager.server.getPlayerList().getPlayer(id);
                if (player != null && pending.initialization.initialized(id) && player.level() == pending.runtime().level())
                    manager.roomPresence.activated(id, pending.matchId().value());
            }
            pending.trace.complete();
            manager.configuration.markBookReferenceDirty();
            manager.nextMatchRoles.consume(pending.rolePins);
            pendingMatchStart = null;
        } catch (RuntimeException failure) {
            pending.trace.complete(false);
            pendingMatchStart = null;
            var failedActive = activeMatch;
            activeMatch = null;
            manager.configuration.markBookReferenceDirty();
            manager.recordEndedMatch(pending.matchId().value());
            RuntimeException cleanup = manager.shutdown.cleanupFailedStart(
                pending.matchId(), pending.session(), pending.runtime(), tick, failedActive);
            if (cleanup != null && cleanup != failure) failure.addSuppressed(cleanup);
            reportStartFailure(pending, failure);
        }
    }

    void participantConnected(UUID player) {
        var pending = pendingMatchStart;
        if (pending == null || pending.initialization == null || pending.session().findPlayer(player) == null) return;
        pending.readiness.forget(player);
        pending.initialization.reinitialize(player);
        pending.updateProgress(MatchPreparationProgress.stage(MatchPreparationStage.INITIALIZING_PARTICIPANTS), manager.server.getTickCount());
    }

    void participantDisconnected(UUID player) {
        var pending = pendingMatchStart;
        if (pending == null || pending.readiness == null) return;
        pending.readiness.forget(player);
    }

    void clientReady(UUID playerId, UUID matchId, long token) {
        var pending = pendingMatchStart;
        if (pending == null || pending.readiness == null || pending.initialization == null) return;
        var player = manager.server.getPlayerList().getPlayer(playerId);
        pending.readiness.accept(playerId, matchId, token, pending.initialization.initialized(playerId), player != null,
            player != null && player.level() == pending.runtime().level(), pending.progress().stage() == MatchPreparationStage.WAITING_FOR_CLIENTS);
    }

    private void abortPreparation(PendingMatchStart pending, long tick, boolean cancelled) {
        pendingMatchStart = null;
        cancelPendingMatchStart = false;
        pending.stopped = true;
        if (pending.trace != null) pending.trace.complete(false);
        manager.worldHost.cancelMatchWorldCreation(pending.matchId());
        if (pending.runtime() != null) manager.worldHost.cancelPreparation(pending.runtime());
        // Cancelling the dependent future leaves the creation continuation available for late cleanup.
        pending.ready().cancel(false);
        RuntimeException cleanup = manager.shutdown.cleanupFailedStart(
            pending.matchId(), pending.session(), pending.runtime(), tick, null);
        manager.configuration.markBookReferenceDirty();
        manager.recordEndedMatch(pending.matchId().value());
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
        var player = manager.server.getPlayerList().getPlayer(pending.initiatedBy);
        if (player != null) player.sendSystemMessage(message.copy().append(" ").append(
            net.minecraft.network.chat.Component.translatable("screen.veiled.setup.reopen")
                .withStyle(style -> style.withColor(net.minecraft.ChatFormatting.AQUA)
                    .withUnderlined(true).withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("/veiled match setup")))));
    }

    private void reportStartFailure(PendingMatchStart pending, Throwable failure) {
        var player = pending.initiatedBy == null ? null : manager.server.getPlayerList().getPlayer(pending.initiatedBy);
        if (player != null) net.methanium.veiled.network.VeiledNetworking.sendFailure(player, "start_match",
            new net.methanium.veiled.server.diagnostic.OperationContext("error.veiled.operation.start_match", List.of()), failure);
        net.methanium.veiled.Veiled.LOGGER.error("Could not start match {} during {}", pending.matchId(), pending.progress().stage(), failure);
    }

    GameStartCheck checkStart() {
        if (manager.session() != null) throw new GameRuleException("WAITING_STATE_REQUIRED");
        WaitingRoster.Snapshot roster = manager.connections.waitingRosterSnapshot();
        List<UUID> participants = roster.participants();
        List<ValidationIssue> issues = new ArrayList<>();
        for (UUID participant : participants) {
            if (!roster.connectedParticipants().contains(participant)) issues.add(new ValidationIssue(
                IssueSeverity.WARNING, "player.roster.offline_explicit", "players",
                    List.of(roster.names().getOrDefault(participant, participant.toString()))));
        }
        if (manager.shutdown.hasPendingCleanup()) issues.add(error("game.cleanup.pending", "runtime"));
        if (pendingMatchStart != null) issues.add(error("game.start.pending", "runtime"));
        if (manager.configuration.saving() || manager.hostedMaps != null && manager.hostedMaps.startBlocked()) issues.add(error("game.setup.saving", "config"));
        if (!manager.previews.pendingPreviews.isEmpty()) issues.add(error("map.preview.pending", "runtime"));
        if (!manager.previews.mapPreviews.isEmpty()) issues.add(error("map.preview.active", "runtime"));
        if (!manager.previews.deferredPreviewCleanup.isEmpty()) issues.add(error("map.preview.cleanup", "runtime"));
        if (!ConfigValidator.errors(manager.configuration.waitingConfig).isEmpty()) issues.add(error("game.config.invalid", "config"));
        MapDefinition map = manager.configuration.waitingConfig.mapId() == null ? null : manager.matchMap(manager.configuration.waitingConfig.mapId());
        if (map == null) issues.add(error("map.selection.missing", "mapId"));
        if (manager.mapAdmin.hasActiveSessions()) {
            issues.add(error("map.edit.active", "runtime"));
        }
        if (manager.editorWorlds.hasRegisteredRuntimes() && !manager.mapAdmin.hasActiveSessions()) {
            issues.add(error("map.edit.runtime_registered", "runtime"));
        }
        if (manager.editorWorlds.hasDeferredCleanup()) {
            issues.add(error("map.cleanup.pending", "runtime"));
        }
        if (manager.editorWorlds.hasPendingPreparation()) {
            issues.add(error("map.edit.pending", "runtime"));
        }

        int playerCount = participants.size();
        if (!manager.validateNextRoleAssignments().isEmpty())
            issues.add(error("game.admin_role_assignments.invalid", "adminRoleAssignments"));
        RosterConfiguration rosterConfiguration = manager.configuration.waitingConfig.roster().configuration();
        manager.configuration.validateRosterConfiguration(rosterConfiguration, playerCount).issues().forEach(issue ->
            issues.add(new ValidationIssue(IssueSeverity.ERROR, issue.code(), "roster", issue.arguments())));
        manager.configuration.roleSynergyIssues(rosterConfiguration, playerCount).forEach(warning ->
            issues.add(new ValidationIssue(IssueSeverity.WARNING, warning.code(), "roster", warning.arguments())));
        var waitingRoster = manager.configuration.waitingConfig.roster();
        if (waitingRoster.automaticallyAdapt() && waitingRoster.sourcePresetId() != null) {
            var preset = manager.content.presets().get(waitingRoster.sourcePresetId());
            if (preset == null || !preset.supports(playerCount)) issues.add(new ValidationIssue(
                IssueSeverity.ERROR, "roster.preset.unsupported", "presetId",
                List.of(waitingRoster.sourcePresetId(), Integer.toString(playerCount))));
        }
        if (map != null && map.kind() != net.methanium.veiled.map.MapKind.MATCH) {
            issues.add(error("map.kind.match_required", "mapId"));
        } else if (map != null) {
            issues.addAll(manager.configuration.matchMapIssues(map, playerCount));
            GameConfig effective = net.methanium.veiled.config.GameConfigResolver.resolve(map.gameDefaults(),
                manager.configuration.waitingConfig.gameOverrides());
            var configIssues = net.methanium.veiled.config.GameConfigValidator.issues(effective);
            configIssues.forEach(issue -> issues.add(new ValidationIssue(IssueSeverity.ERROR, "game_config." + issue.code(),
                issue.settingId(), issue.arguments())));
            var matchConfigIssues = net.methanium.veiled.config.MatchGameConfigValidator.issues(
                effective, rosterConfiguration, playerCount);
            matchConfigIssues.forEach(issue -> issues.add(
                new ValidationIssue(IssueSeverity.ERROR, "game_config." + issue.code(),
                    issue.settingId(), issue.arguments())));
            if (configIssues.isEmpty() && matchConfigIssues.stream().noneMatch(issue -> issue.code().startsWith("hitman_"))) {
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
                || !ConfigValidator.errors(manager.configuration.waitingConfig).isEmpty()) {
            return List.of();
        }
        int contractLength = net.methanium.veiled.game.MatchParameters
            .snapshot(effectiveConfig, rosterConfiguration).roleRules()
            .get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH);
        int minimumEligible = manager.configuration.minimumHitmanEligibleSlots(rosterConfiguration, playerCount);
        if (contractLength > minimumEligible) {
            return List.of(new ValidationIssue(IssueSeverity.ERROR, "game.hitman.contract_too_large", "hitmanTargetListLength",
                List.of(Integer.toString(contractLength), Integer.toString(minimumEligible))));
        }
        return List.of();
    }

    List<String> startErrors() {
        return checkStart().issues().stream().filter(issue -> issue.severity() == IssueSeverity.ERROR)
            .map(ValidationIssue::diagnostic).toList();
    }

    static ValidationIssue error(String code, String path) {
        return new ValidationIssue(IssueSeverity.ERROR, code, path);
    }
}
