package net.methanium.veiled.game;

import java.util.Comparator;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.debug.MatchAuditLog;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.journal.MatchJournal;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.action.ActionEngine;
import net.methanium.veiled.game.action.AbilityExecutor;
import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.action.EffectResolver;
import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.action.NightResolver;
import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.action.ResolutionContext;
import net.methanium.veiled.game.death.DeathRequest;
import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.game.death.DeathService;
import net.methanium.veiled.game.death.LifeService;
import net.methanium.veiled.game.death.ExecutionService;
import net.methanium.veiled.game.event.GameEventBus;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.event.TriggerDispatch;
import net.methanium.veiled.game.resolution.RuleResolutionCoordinator;
import net.methanium.veiled.game.information.KnowledgeEntry;
import net.methanium.veiled.game.information.Observation;
import net.methanium.veiled.game.information.InformationService;
import net.methanium.veiled.game.information.GrimoireService;
import net.methanium.veiled.game.lifecycle.MatchLifecycleController;
import net.methanium.veiled.game.information.registration.RegistrationService;
import net.methanium.veiled.game.history.ExecutionRecord;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.MeetingRecord;
import net.methanium.veiled.game.meeting.MeetingController;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.player.SeatService;
import net.methanium.veiled.game.prompt.PromptService;
import net.methanium.veiled.game.role.RoleService;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.EffectiveRolePool;
import net.methanium.veiled.game.role.RosterPlanner;
import net.methanium.veiled.game.role.RosterScenario;
import net.methanium.veiled.game.role.RoleKnowledgeService;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.win.WinConditionEvaluator;
import net.methanium.veiled.game.status.StatusService;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.position.PositionController;
import net.methanium.veiled.position.PositionAssignment;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.game.setup.MatchSetupService;
import net.methanium.veiled.server.GameRuleException;
import net.methanium.veiled.server.HandStateService;

public final class GameSession {
    public record ShutdownProgress(
        boolean worldReleaseReady,
        boolean ancillaryComplete,
        RuntimeException worldFailure,
        RuntimeException ancillaryFailure
    ) {
        public boolean complete() {
            return worldReleaseReady && ancillaryComplete;
        }
    }

    private final MatchId matchId;
    private final ContentCatalog content;
    private final EffectiveRolePool rolePool;
    private final List<RosterScenario> publicRosterScenarios;
    private final GameConfig config;
    private final MapDefinition map;
    private final ArchetypePreset publicPreset;

    private final Map<
        UUID,
        GamePlayer
    > players;

    private final ActionEngine actions;
    private final NightResolver nightResolver;
    private final StatusService statusService;
    private final MeetingController meeting;
    private final PositionController positions;
    private final WinConditionEvaluator winConditions;
    private final AbilityExecutor abilityExecutor;
    private final EffectResolver effectResolver;
    private final InformationService information;
    private final GameEventBus events;
    private final MatchAuditLog auditLog;
    private final MatchAuditStore auditStore;
    private MatchJournal journal;
    private final MatchLedger ledger = new MatchLedger();
    private final DeathService deathService;
    private final LifeService lifeService;
    private final ExecutionService executionService;
    private final RoleService roleService;
    private final SeatService seatService;
    private final GrimoireService grimoireService;
    private final RegistrationService registrationService;
    private final PromptService promptService;
    private final RuleResolutionCoordinator resolutionCoordinator;
    private final MatchViews views;
    private final MatchHost host;
    private final MatchSetupService setup;
    private final MatchLifecycleController lifecycle;
    private final GameRandom random;
    private final long seed;
    private final HandStateService hands;
    private final MatchPresentation presentation;

    private RoleRoster roster;

    private GameOutcome outcome;
    private boolean closed;
    private boolean presentationStarted;
    private boolean journalClosed;
    private boolean auditSaved;
    private boolean transientStateCleared;
    private boolean presentationEnded;
    private boolean positionsCleared;
    private final Set<UUID> releasedParticipants = new java.util.HashSet<>();
    private final Set<UUID> endedViews = new java.util.HashSet<>();

    public GameSession(
        MatchHost host,
        GameConfig config,
        ArchetypePreset publicPreset,
        MapDefinition map,
        Map<UUID, GamePlayer> players,
        RoleRoster preparedRoster,
        long seed,
        HandStateService hands,
        MatchAuditStore auditStore
    ) {
        this(MatchId.create(), host, config, publicPreset, map, players, preparedRoster, seed, hands, auditStore,
            ContentCatalog.fromRegistries());
    }

    public GameSession(
        MatchHost host, GameConfig config, ArchetypePreset publicPreset, MapDefinition map,
        Map<UUID, GamePlayer> players, RoleRoster preparedRoster, long seed, HandStateService hands,
        MatchAuditStore auditStore, ContentCatalog content
    ) {
        this(MatchId.create(), host, config, publicPreset, map, players, preparedRoster, seed, hands, auditStore, content);
    }

    public GameSession(
        MatchId matchId, MatchHost host, GameConfig config, ArchetypePreset publicPreset, MapDefinition map,
        Map<UUID, GamePlayer> players, RoleRoster preparedRoster, long seed, HandStateService hands,
        MatchAuditStore auditStore, ContentCatalog content
    ) {
        this(matchId, host, config, publicPreset, map, players, preparedRoster, seed, hands, auditStore, content,
            content.possibleRoleIds(publicPreset));
    }

    public GameSession(
        MatchId matchId, MatchHost host, GameConfig config, ArchetypePreset publicPreset, MapDefinition map,
        Map<UUID, GamePlayer> players, RoleRoster preparedRoster, long seed, HandStateService hands,
        MatchAuditStore auditStore, ContentCatalog content, java.util.Set<String> roleIds
    ) {
        this.matchId = java.util.Objects.requireNonNull(matchId);
        this.content = java.util.Objects.requireNonNull(content);
        this.rolePool = new EffectiveRolePool(roleIds);
        this.publicRosterScenarios = new RosterPlanner(content)
            .publicScenarios(publicPreset, players.size(), this.rolePool.roleIds());
        if (publicRosterScenarios.isEmpty()) {
            throw new IllegalArgumentException("Match was created with a role pool that has no legal public roster scenario.");
        }
        this.config = config;
        this.publicPreset = publicPreset;
        this.map = map;
        this.players = players;
        this.roster = preparedRoster;
        this.seed = seed;
        this.hands = hands;
        this.host = java.util.Objects.requireNonNull(host);
        this.random = new GameRandom(seed);

        this.auditLog = new MatchAuditLog();
        this.auditStore = auditStore;
        this.views = host.views(this);
        this.presentation = host.presentation(this);
        this.abilityExecutor = new AbilityExecutor(this);
        this.effectResolver = new EffectResolver(this);
        this.actions = new ActionEngine(this, abilityExecutor, effectResolver);
        this.nightResolver = new NightResolver(this, abilityExecutor, effectResolver);
        this.statusService = new StatusService(this);
        this.meeting = new MeetingController(this);
        this.positions = new PositionController(config, host.movement(), views::publish);
        this.winConditions = new WinConditionEvaluator(this);
        this.information = new InformationService(this);
        this.events = new GameEventBus(this, abilityExecutor);
        this.deathService = new DeathService(this);
        this.lifeService = new LifeService(this);
        this.executionService = new ExecutionService(this);
        this.roleService = new RoleService(this);
        this.seatService = new SeatService(this);
        this.grimoireService = new GrimoireService(this);
        this.registrationService = new RegistrationService(this);
        this.promptService = new PromptService(this);
        this.resolutionCoordinator = new RuleResolutionCoordinator(this);
        this.setup = new MatchSetupService(this);
        this.lifecycle = new MatchLifecycleController(this, nightResolver);
    }

    public GameConfig config() {
        return config;
    }

    public MatchId matchId() { return matchId; }

    public ContentCatalog content() {
        return content;
    }

    public java.util.Set<String> possibleRoleIds() {
        return rolePool.roleIds();
    }

    public List<RosterScenario> publicRosterScenarios() {
        return publicRosterScenarios;
    }

    public GameRandom random() { return random; }
    public long seed() { return seed; }

    public MapDefinition map() {
        return map;
    }

    public net.methanium.veiled.map.PlayerSlot slot(GamePlayer player) {
        int index = player.seatIndex();
        if (index < 0 || index >= map.playerSlots().size()) {
            throw new IllegalStateException("Player has invalid seat index: " + player.id() + " -> " + index);
        }
        return map.playerSlots().get(index);
    }

    public MatchPhase phase() {
        return lifecycle.phase();
    }

    public long currentTick() {
        return lifecycle.currentTick();
    }

    public net.methanium.veiled.game.history.FactContext factContext() {
        return new net.methanium.veiled.game.history.FactContext(round(), phase(), currentTick());
    }

    public GamePlayer player(UUID id) {
        GamePlayer player = players.get(id);

        if (player == null) {
            throw new IllegalArgumentException(
                "No such player: " + id
            );
        }

        return player;
    }

    public GamePlayer findPlayer(UUID id) {
        return players.get(id);
    }

    public GamePlayer requireParticipant(UUID id) {
        GamePlayer player = findPlayer(id);
        if (player == null) throw new GameRuleException("NOT_PARTICIPANT");
        return player;
    }

    public net.methanium.veiled.game.meeting.HandState handState(UUID player) {
        return hands.get(player);
    }

    public List<GamePlayer> players() {
        return List.copyOf(players.values());
    }

    public List<GamePlayer> playersBySeat() {
        return players().stream()
            .sorted(
                Comparator.comparingInt(
                    GamePlayer::seatIndex
                )
            )
            .toList();
    }

    public ArchetypePreset publicPreset() {
        return publicPreset;
    }

    public RoleRoster roster() {
        return roster;
    }

    public RoleKnowledgeService roleKnowledge() {
        return new RoleKnowledgeService(this);
    }

    public long phaseTicksRemaining() {
        return lifecycle.phaseTicksRemaining();
    }

    public long nightMinimumTicksRemaining() { return lifecycle.nightMinimumTicksRemaining(); }

    public int round() { return lifecycle.round(); }

    void advanceRound() { lifecycle.advanceRound(); }

    public PositionController positionController() { return positions; }

    public StatusService statuses() { return statusService; }

    public InformationService information() { return information; }

    public MatchLedger ledger() { return ledger; }
    public MatchJournal journal() { return journal; }

    public DeathService deaths() { return deathService; }
    public LifeService life() { return lifeService; }
    public ExecutionService execution() { return executionService; }
    public RoleService roles() { return roleService; }
    public SeatService seats() { return seatService; }
    public GrimoireService grimoire() { return grimoireService; }
    public RegistrationService registration() { return registrationService; }
    public PromptService prompts() { return promptService; }
    public RuleResolutionCoordinator resolution() { return resolutionCoordinator; }
    public EffectResolver effects() { return effectResolver; }
    public GameEventBus events() { return events; }
    public ActionEngine actions() { return actions; }
    public MatchViews views() { return views; }
    public MatchHost host() { return host; }

    public boolean phaseDeadlineExpired() { return lifecycle.deadlineExpired(); }
    public boolean finished() { return lifecycle.finished(); }

    public void audit(String type, String data) { auditLog.record(currentTick(), round(), phase(), type, data); }

    public AbilityInstance newAbilityInstance(GamePlayer player, AbilityDefinition definition) {
        String id = matchId.value() + ":ability:" + player.id() + ":" + player.roleGeneration()
            + ":" + player.abilities().size() + ":" + definition.id();
        return new AbilityInstance(UUID.nameUUIDFromBytes(id.getBytes(java.nio.charset.StandardCharsets.UTF_8)), definition);
    }

    public List<net.methanium.veiled.debug.AuditEntry> auditEntries() { return auditLog.entries(); }

    public void saveAudit(java.nio.file.Path path) throws java.io.IOException { auditStore.save(path, auditLog); }

    public PositionAssignment positionFor(UUID id) {
        return positions.assignment(id);
    }

    public String playerName(UUID id) {
        return host.playerName(id);
    }

    public AbilityInstance findAbility(
        GamePlayer player,
        UUID abilityInstanceId
    ) {
        return player.abilities().stream()
            .filter(ability ->
                ability.instanceId()
                    .equals(abilityInstanceId)
            )
            .findFirst()
            .orElseThrow(() ->
                new IllegalArgumentException(
                    "No such ability "
                    + abilityInstanceId
                )
            );
    }

    public void tick(
        long currentTick
    ) {
        lifecycle.tick(currentTick);
    }

    public MeetingController meeting() {
        return meeting;
    }

    public MatchPresentation presentation() { return presentation; }

    public void beginMeetingDiscussion() {
        meeting.beginDiscussion(currentTick());
        views.publishAll();
    }

    public void onMeetingFinished() {
        lifecycle.onMeetingFinished();
    }

    public void beginGameEnd() {
        lifecycle.beginGameEnd();
    }

    public void onDeathsFinalized(List<DeathRecord> deaths) {
        boolean publicNow = !concealLifeChanges();
        for (DeathRecord death : deaths) {
            presentation.splash(death.victim(), "splash.veiled.death.title", "splash.veiled.death.subtitle");
            if (publicNow) presentation.revealLifeState(death.victim());
        }
        if (publicNow && !deaths.isEmpty()) views.publishAll();
    }

    private boolean concealLifeChanges() {
        return switch (phase()) {
            case RETURN_HOME, NIGHT_SELECTION, NIGHT_RESOLUTION -> true;
            default -> false;
        };
    }

    public void onPlayerRevived(UUID playerId) {
        if (concealLifeChanges()) return;
        presentation.revealLifeState(playerId);
        views.publishAll();
    }

    public void queueMorningObservation(
        Observation observation
    ) {
        lifecycle.queueMorningObservation(observation);
    }

    public void nominate(UUID nominator, UUID nominee) {
        requireParticipant(nominator);
        meeting.nominate(nominator, nominee);
    }

    public void selectAbility(UUID actor, UUID abilityInstance, AbilityTarget target) {
        requireParticipant(actor);
        actions.select(actor, abilityInstance, target);
        views.publishAll();
    }

    public void clearNightDecision(UUID actor, UUID abilityInstance) {
        requireParticipant(actor);
        actions.clearNightDecision(actor, abilityInstance);
        views.publishAll();
    }

    public void forceCloseNightSelection() {
        lifecycle.forceCloseNightSelection();
        views.publishAll();
    }

    public void setNightReady(UUID playerId, boolean ready) {
        requireParticipant(playerId);
        actions.setNightReady(playerId, ready);
        views.publish(playerId);
    }

    public void passAbility(UUID actor, UUID abilityInstance) {
        requireParticipant(actor);
        actions.passNightAbility(actor, abilityInstance);
        views.publishAll();
    }

    public void answerPrompt(UUID playerId, UUID promptId, AbilityTarget target) {
        requireParticipant(playerId);
        promptService.answer(playerId, promptId, target);
        views.publishAll();
    }

    public void skipPrompt(UUID playerId, UUID promptId) {
        requireParticipant(playerId);
        promptService.skip(playerId, promptId);
        views.publishAll();
    }

    public void start() {
        lifecycle.initializeTick(host.currentTick());
        setup.initialize(roster);
        captureInitialPlayerState();
        journal = MatchJournal.open(this);
        journal.writeIntroduction(this);
        initializeParticipants();
        presentationStarted = true;
        presentation.beginMatch();
        audit("match_seed", Long.toString(seed));
        audit("role_assignment", roster.assignments().toString());
        journal.beginInitialInformation();
        resolveEvent(new GameEvent.GameStarted());
        lifecycle.beginInitialNight();
    }

    private void captureInitialPlayerState() {
        for (GamePlayer player : playersBySeat()) {
            var actual = player.role().startingDefinition();
            var apparent = player.role().apparentDefinition();
            ledger.initialPlayer(factContext(), new net.methanium.veiled.game.history.PlayerInitialState(
                player.id(), playerName(player.id()), player.seatIndex(),
                new net.methanium.veiled.game.history.RoleSnapshot(actual.id(), actual.team(), actual.archetype()),
                new net.methanium.veiled.game.history.RoleSnapshot(apparent.id(), apparent.team(), apparent.archetype())));
        }
    }

    void beginInitialNightForTesting(long tick) {
        lifecycle.initializeTick(tick);
        if (journal != null) journal.close();
        journal = MatchJournal.inMemory(this);
        lifecycle.beginInitialNight();
    }

    void beginLaterNightForTesting(long tick) {
        lifecycle.initializeTick(tick);
        lifecycle.advanceRound();
        if (journal != null) journal.close();
        journal = MatchJournal.inMemory(this);
        lifecycle.beginInitialNight();
    }

    void beginFreeDayForTesting(long tick) {
        if (journal != null) journal.close();
        journal = MatchJournal.inMemory(this);
        lifecycle.beginFreeDayForTesting(tick);
    }

    void beginMeetingForTesting(long tick) {
        if (journal != null) journal.close();
        journal = MatchJournal.inMemory(this);
        lifecycle.beginMeetingForTesting(tick);
    }

    private void initializeParticipants() {
        for (GamePlayer gamePlayer : players.values()) {
            positions.assign(gamePlayer.id(), new PositionAssignment(PositionKind.HOUSE, slot(gamePlayer).house(), true));
            host.initializeParticipant(gamePlayer.id(), slot(gamePlayer).house());
        }
    }

    public void restoreMatchState(UUID playerId) {
        GamePlayer gamePlayer =
            findPlayer(playerId);

        if (gamePlayer == null) {
            return;
        }

        host.prepareReconnectedParticipant(gamePlayer.id());

        positions.teleportToAssignment(gamePlayer.id());

        presentation.restoreParticipant(playerId);
        presentation.setNomineeGlow(gamePlayer.id(), phase() == MatchPhase.MEETING
            && gamePlayer.id().equals(meeting.currentNominee()));
        host.enforceRestrictedInventory(gamePlayer.id());
        views.publish(gamePlayer.id());
    }

    public void resolveEvent(GameEvent event) {
        resolveEvents(List.of(event));
    }

    public void resolveEvents(List<? extends GameEvent> events) {
        resolutionCoordinator.enqueueBatch(List.copyOf(events));
        resolutionCoordinator.pump();
    }

    public AbilityResolution executeTriggered(AbilityIntent intent, GameEvent event) {
        return abilityExecutor.execute(intent, event);
    }

    public void applyAbilityResolutions(List<AbilityResolution> results) {
        applyAbilityResolutions(results, DeathCause.ABILITY);
    }

    public void applyAbilityResolutions(List<AbilityResolution> results, DeathCause cause) {
        var applied = effectResolver.apply(results, cause);
        resolutionCoordinator.enqueueBatch(applied.producedEvents());
        resolutionCoordinator.pump();
    }

    public void resetAbilityUses(UseResetPolicy policy) {
        for (GamePlayer player : players()) {
            for (AbilityInstance ability : player.abilities()) {
                if (ability.definition().resetPolicy() == policy) ability.resetUses();
            }
        }
    }

    public boolean checkWinConditions() {
        if (outcome != null) return true;
        if (!resolutionCoordinator.stable()) return false;
        var result = winConditions.evaluate();

        if (result.isPresent()) {
            this.outcome = result.get();
            long evaluatedAfter = ledger.latestFactId();
            List<net.methanium.veiled.game.history.PlayerFinalState> finalPlayers = playersBySeat().stream()
                .map(player -> {
                    var role = player.role().definition();
                    return new net.methanium.veiled.game.history.PlayerFinalState(player.id(), player.alive(),
                        new net.methanium.veiled.game.history.RoleSnapshot(role.id(), role.team(), role.archetype()));
                }).toList();
            ledger.outcome(factContext(), new net.methanium.veiled.game.history.MatchOutcomeRecord(
                outcome, evaluatedAfter, finalPlayers));
            if (journal != null && journal.path() != null) {
                try {
                    java.nio.file.Files.writeString(
                        net.methanium.veiled.journal.JournalPaths.narrativeBeside(journal.path()),
                        new net.methanium.veiled.journal.NarrativeDossierRenderer().render(this),
                        java.nio.charset.StandardCharsets.UTF_8);
                } catch (java.io.IOException exception) {
                    throw new IllegalStateException("Could not write narrative dossier", exception);
                }
            }
            if (journal != null) journal.gameEnded(outcome);
            audit("game_outcome", outcome.winningTeam() + ":" + outcome.ruleId());
            return true;
        }

        return false;
    }

    public GameOutcome outcome() {
        return outcome;
    }

    public void onResolutionStable() {
        if (phase() == MatchPhase.GAME_END) return;
        if (phase() == MatchPhase.NIGHT_SELECTION) {
            List<UUID> invalidated = actions.revalidateReadyPlayers();
            if (!invalidated.isEmpty()) views.publishAll();
        }
        meeting.removeDeadExecutionBoardOccupants();
        meeting.onResolutionStable();
        if (phase() == MatchPhase.FREE_DAY || phase() == MatchPhase.MEETING
                && meeting.state() != MeetingState.EXECUTING
                && meeting.state() != MeetingState.FINISHED) {
            if (checkWinConditions()) beginGameEnd();
        }
    }
    public boolean executePlayer(UUID playerId) {
        List<DeathRecord> records = executionService.execute(
            new net.methanium.veiled.game.action.ExecutionEffect(playerId, playerId, true));
        resolutionCoordinator.enqueueBatch(records.stream().map(record -> (GameEvent) new GameEvent.PlayerDied(record)).toList());
        resolutionCoordinator.pump();
        if (!records.isEmpty()) presentation.splashAll("splash.veiled.execution.title",
            "splash.veiled.execution.subtitle", playerName(playerId));
        audit("execution", playerId.toString());
        return !records.isEmpty();
    }

    public ShutdownProgress attemptShutdown() {
        if (closed) return new ShutdownProgress(true, true, null, null);
        RuntimeException worldFailure = null;
        RuntimeException ancillaryFailure = null;
        if (!journalClosed) {
            try {
                if (journal != null) {
                    if (outcome == null) {
                        journal.section("Match End");
                        journal.line("The match ended without a resolved winner.");
                    }
                    journal.close();
                }
                journalClosed = true;
            } catch (RuntimeException exception) {
                ancillaryFailure = appendFailure(ancillaryFailure, exception);
            }
        }
        if (!auditSaved) {
            try {
                auditStore.save(matchId, seed, auditLog);
                auditSaved = true;
            } catch (java.io.IOException exception) {
                ancillaryFailure = appendFailure(ancillaryFailure,
                    new IllegalStateException("Could not save audit log for match " + matchId, exception));
            } catch (RuntimeException exception) {
                ancillaryFailure = appendFailure(ancillaryFailure, exception);
            }
        }
        if (!transientStateCleared) {
            try {
                lifecycle.clearTransientState();
                meeting.clearPendingNomineePresentation();
                transientStateCleared = true;
            } catch (RuntimeException exception) {
                ancillaryFailure = appendFailure(ancillaryFailure, exception);
            }
        }
        if (!presentationEnded) {
            try {
                if (presentationStarted) presentation.endMatch();
                presentationEnded = true;
            } catch (RuntimeException exception) {
                ancillaryFailure = appendFailure(ancillaryFailure, exception);
            }
        }
        if (!positionsCleared) {
            try {
                positions.clear();
                positionsCleared = true;
            } catch (RuntimeException exception) {
                ancillaryFailure = appendFailure(ancillaryFailure, exception);
            }
        }
        for (GamePlayer gamePlayer : players()) {
            UUID id = gamePlayer.id();
            if (!releasedParticipants.contains(id)) {
                try {
                    host.releaseParticipant(id);
                    releasedParticipants.add(id);
                } catch (RuntimeException exception) {
                    worldFailure = appendFailure(worldFailure, exception);
                    continue;
                }
            }
            if (!endedViews.contains(id)) {
                try {
                    views.sessionEnded(id);
                    endedViews.add(id);
                } catch (RuntimeException exception) {
                    ancillaryFailure = appendFailure(ancillaryFailure, exception);
                }
            }
        }
        closed = shutdownComplete();
        return new ShutdownProgress(readyForWorldRelease(), ancillaryShutdownComplete(), worldFailure,
            ancillaryFailure);
    }

    private static RuntimeException appendFailure(RuntimeException current, RuntimeException next) {
        if (next == null) return current;
        if (current == null) return next;
        current.addSuppressed(next);
        return current;
    }

    public void shutdown() {
        ShutdownProgress progress = attemptShutdown();
        RuntimeException failure = appendFailure(progress.worldFailure(), progress.ancillaryFailure());
        if (failure != null) throw failure;
    }

    public boolean readyForWorldRelease() {
        return releasedParticipants.size() == players().size();
    }

    public boolean ancillaryShutdownComplete() {
        return journalClosed && auditSaved && transientStateCleared && presentationEnded
            && positionsCleared && endedViews.size() == players().size();
    }

    public List<String> pendingAncillaryShutdownSteps() {
        List<String> pending = new java.util.ArrayList<>();
        if (!journalClosed) pending.add("journal");
        if (!auditSaved) pending.add("audit");
        if (!transientStateCleared) pending.add("transient-state");
        if (!presentationEnded) pending.add("presentation");
        if (!positionsCleared) pending.add("positions");
        int missingViews = players().size() - endedViews.size();
        if (missingViews > 0) pending.add("session-ended-views:" + missingViews);
        return List.copyOf(pending);
    }

    public boolean shutdownComplete() {
        return readyForWorldRelease() && ancillaryShutdownComplete();
    }

    public void abort() {
        shutdown();
    }
}
