package net.methanium.veiled.game;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.debug.MatchAuditLog;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.journal.MatchJournal;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.action.ActionEngine;
import net.methanium.veiled.game.action.CollectiveNightActionService;
import net.methanium.veiled.game.action.AbilityExecutor;
import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.action.EffectResolver;
import net.methanium.veiled.game.action.NightResolver;
import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.game.death.DeathService;
import net.methanium.veiled.game.death.LifeService;
import net.methanium.veiled.game.death.ExecutionService;
import net.methanium.veiled.game.event.GameEventBus;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.resolution.RuleResolutionCoordinator;
import net.methanium.veiled.game.information.Observation;
import net.methanium.veiled.game.information.InformationService;
import net.methanium.veiled.game.information.GrimoireService;
import net.methanium.veiled.game.lifecycle.MatchLifecycleController;
import net.methanium.veiled.game.information.registration.RegistrationService;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.meeting.MeetingController;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.player.SeatService;
import net.methanium.veiled.game.prompt.PromptService;
import net.methanium.veiled.game.role.RoleService;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RosterPlanner;
import net.methanium.veiled.game.role.RosterScenario;
import net.methanium.veiled.game.role.RoleKnowledgeService;
import net.methanium.veiled.game.status.StatusService;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.position.PositionController;
import net.methanium.veiled.position.PositionAssignment;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.server.GameRuleException;
import net.methanium.veiled.server.HandStateService;

public final class GameSession {
    private final MatchId matchId;
    private final net.methanium.veiled.game.admin.MatchClock clock = new net.methanium.veiled.game.admin.MatchClock();
    private long sampledServerTick;
    public boolean paused() { return clock.paused(); }
    public void initializeClock(long tick) {
        if (!clock.initialized()) clock.initialize(tick);
        lifecycle.initializeTick(clock.sample(tick));
        sampledServerTick = tick;
    }
    public boolean canPause() {
        return !finished() && resolution().stable()
            && resolution().status() == net.methanium.veiled.game.resolution.ResolutionStatus.STABLE && (phase() == MatchPhase.FREE_DAY
            || phase() == MatchPhase.NIGHT_SELECTION && !actions.inputsFrozen()
            || phase() == MatchPhase.MEETING && meeting.state() == MeetingState.DISCUSSION);
    }
    public net.methanium.veiled.game.admin.AdminResult setPaused(boolean paused, long tick,
            net.methanium.veiled.game.admin.AdminActor actor) {
        if (paused == paused()) {
            initializeClock(tick);
            return net.methanium.veiled.game.admin.AdminResult.unchanged("pause_unchanged");
        }
        if (paused && !canPause()) return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.LOCKED, "pause_boundary_required");
        if (paused) clock.pause(tick);
        else clock.resume(tick);
        sampledServerTick = tick;
        lifecycle.initializeTick(clock.now());
        audit(paused ? "admin_pause" : "admin_resume", actor.toString());
        views.publishAll();
        return net.methanium.veiled.game.admin.AdminResult.applied(paused ? "match_paused" : "match_resumed");
    }
    public void leavePauseForGameEnd() {
        if (clock.initialized() && paused()) {
            clock.resume(sampledServerTick);
            lifecycle.initializeTick(clock.now());
        }
    }
    public void requirePlayerInputs() {
        if (paused()) throw new GameRuleException("MATCH_PAUSED");
        if (resolution().evaluating()) throw new GameRuleException("RESOLUTION_PENDING");
        if (resolution().status() == net.methanium.veiled.game.resolution.ResolutionStatus.FAILED)
            throw new GameRuleException("RESOLUTION_FAILED");
    }
    private final ContentCatalog content;
    private final RosterConfiguration rosterConfiguration;
    private final MatchParameters matchParameters;
    private final net.methanium.veiled.game.effect.CommittedEffectService committedEffects;
    private final List<RosterScenario> publicRosterScenarios;
    private final GameConfig config;
    private final MapDefinition map;

    private final Map<UUID, GamePlayer> players;

    private final ActionEngine actions;
    private final CollectiveNightActionService collectiveNightActions;
    private final StatusService statusService;
    private final net.methanium.veiled.game.ability.AbilitySuppressionService suppressions;
    private final MeetingController meeting;
    private final PositionController positions;
    private final SessionOutcome outcome;
    private net.methanium.veiled.recap.model.MatchRecap sealedRecap;
    private final AbilityExecutor abilityExecutor;
    private final EffectResolver effectResolver;
    private final InformationService information;
    private final GameEventBus events;
    private final MatchAuditLog auditLog;
    private final MatchAuditStore auditStore;
    private MatchJournal journal;
    private final MatchLedger ledger = new MatchLedger();
    private final net.methanium.veiled.game.admin.AdminDecisionProvenance adminDecisionProvenance =
        new net.methanium.veiled.game.admin.AdminDecisionProvenance(this);
    private final net.methanium.veiled.game.admin.AdminDecisionService adminDecisions =
        new net.methanium.veiled.game.admin.AdminDecisionService(this);
    public net.methanium.veiled.game.admin.AdminDecisionProvenance adminDecisionProvenance() { return adminDecisionProvenance; }
    public net.methanium.veiled.game.admin.AdminDecisionService adminDecisions() { return adminDecisions; }
    private final net.methanium.veiled.game.role.RoleAcquisitionService acquisitions =
        new net.methanium.veiled.game.role.RoleAcquisitionService(this);
    private final net.methanium.veiled.game.admin.AdminRoleService adminRoles =
        new net.methanium.veiled.game.admin.AdminRoleService(this, acquisitions);
    public net.methanium.veiled.game.admin.AdminRoleService adminRoles() { return adminRoles; }
    public boolean supportsRoleAcquisition(String roleId) { return acquisitions.supports(roleId); }
    public net.methanium.veiled.game.role.RoleAcquisitionService roleAcquisitions() { return acquisitions; }
    private final net.methanium.veiled.game.history.HouseEntryService houseEntries = new net.methanium.veiled.game.history.HouseEntryService(this);
    public net.methanium.veiled.game.history.HouseEntryService houseEntries() { return houseEntries; }
    private final net.methanium.veiled.game.core.SelectedRoleState selectedRoles = new net.methanium.veiled.game.core.SelectedRoleState(this);
    public net.methanium.veiled.game.core.SelectedRoleState selectedRoles() { return selectedRoles; }
    private final net.methanium.veiled.game.information.lunatic.LunaticObservationService lunaticObservations =
        new net.methanium.veiled.game.information.lunatic.LunaticObservationService(this);
    public net.methanium.veiled.game.information.lunatic.LunaticObservationService lunaticObservations() { return lunaticObservations; }
    private final net.methanium.veiled.game.action.NightResponseService nightResponses =
        new net.methanium.veiled.game.action.NightResponseService(this);
    public net.methanium.veiled.game.action.NightResponseService nightResponses() { return nightResponses; }
    private final net.methanium.veiled.game.role.RoleTransitionService roleTransitions = new net.methanium.veiled.game.role.RoleTransitionService(this);
    public net.methanium.veiled.game.role.RoleTransitionService roleTransitions() { return roleTransitions; }
    private final net.methanium.veiled.game.role.apparent.ApparentRoleService apparentRoles = new net.methanium.veiled.game.role.apparent.ApparentRoleService(this);
    public net.methanium.veiled.game.role.apparent.ApparentRoleService apparentRoles() { return apparentRoles; }
    private final net.methanium.veiled.game.action.NightContinuationService nightContinuations;
    public net.methanium.veiled.game.action.NightContinuationService nightContinuations() { return nightContinuations; }
    private final net.methanium.veiled.game.action.NightDeferralService nightDeferrals = new net.methanium.veiled.game.action.NightDeferralService(this);
    private final net.methanium.veiled.game.role.AbsentGoodRoleReservations absentGoodRoles =
        new net.methanium.veiled.game.role.AbsentGoodRoleReservations(this);
    private final net.methanium.veiled.game.schedule.MatchSchedule schedule = new net.methanium.veiled.game.schedule.MatchSchedule(this);
    private final net.methanium.veiled.game.meeting.MeetingVoteEffects voteEffects =
        new net.methanium.veiled.game.meeting.MeetingVoteEffects(this);
    private final net.methanium.veiled.game.memory.RuntimeMemory memory = new net.methanium.veiled.game.memory.RuntimeMemory();
    private final DeathService deathService;
    private final LifeService lifeService;
    private final ExecutionService executionService;
    private final RoleService roleService;
    private final SeatService seatService;
    private final GrimoireService grimoireService;
    private final RegistrationService registrationService;
    private final PromptService promptService;
    private final net.methanium.veiled.game.choice.DeferredChoiceService choices =
        new net.methanium.veiled.game.choice.DeferredChoiceService(this);
    public net.methanium.veiled.game.choice.DeferredChoiceService choices() { return choices; }
    private final RuleResolutionCoordinator resolutionCoordinator;
    private final ViewInvalidation views;
    private final MatchHost host;
    private final SessionShutdown shutdown;
    private final SessionParticipants participants;
    private final MatchLifecycleController lifecycle;
    private final java.util.EnumMap<RandomDomain, GameRandom> randomStreams = new java.util.EnumMap<>(RandomDomain.class);
    private final long seed;
    private final HandStateService hands;
    private final MatchPresentation presentation;
    private final net.methanium.veiled.game.participation.ParticipationService participation;
    private final net.methanium.veiled.game.item.MatchItemSystems itemSystems;

    private final RoleRoster roster;
    private final net.methanium.veiled.game.setup.MatchSetupPlan setupPlan;

    public GameSession(MatchId matchId, MatchHost host, GameConfig config, RosterConfiguration rosterConfiguration,
            MapDefinition map, Map<UUID, GamePlayer> players, RoleRoster preparedRoster, long seed,
            HandStateService hands, MatchAuditStore auditStore, ContentCatalog content) {
        this(matchId, host, config, rosterConfiguration, map, players, preparedRoster, seed, hands, auditStore,
            content, net.methanium.veiled.game.setup.MatchSetupPlan.empty());
    }

    public GameSession(MatchId matchId, MatchHost host, GameConfig config, RosterConfiguration rosterConfiguration,
            MapDefinition map, Map<UUID, GamePlayer> players, RoleRoster preparedRoster, long seed,
            HandStateService hands, MatchAuditStore auditStore, ContentCatalog content,
            net.methanium.veiled.game.setup.MatchSetupPlan setupPlan) {
        this(matchId, host, config, rosterConfiguration, map, players, preparedRoster, seed, hands, auditStore, content,
            setupPlan, new net.methanium.veiled.game.role.RosterAnalysisService(new RosterPlanner(content)));
    }

    public GameSession(MatchId matchId, MatchHost host, GameConfig config, RosterConfiguration rosterConfiguration,
            MapDefinition map, Map<UUID, GamePlayer> players, RoleRoster preparedRoster, long seed,
            HandStateService hands, MatchAuditStore auditStore, ContentCatalog content,
            net.methanium.veiled.game.setup.MatchSetupPlan setupPlan,
            net.methanium.veiled.game.role.RosterAnalysisService rosterAnalysis) {
        this.matchId = java.util.Objects.requireNonNull(matchId);
        this.content = java.util.Objects.requireNonNull(content);
        this.rosterConfiguration = java.util.Objects.requireNonNull(rosterConfiguration);
        this.matchParameters = MatchParameters.snapshot(config, rosterConfiguration);
        this.committedEffects = new net.methanium.veiled.game.effect.CommittedEffectService(this);
        this.publicRosterScenarios = rosterAnalysis.publicScenarios(rosterConfiguration, players.size());
        if (publicRosterScenarios.isEmpty()) {
            throw new IllegalArgumentException("Match was created with no legal public roster scenario.");
        }
        this.config = config;
        this.map = map;
        this.players = players;
        this.roster = preparedRoster;
        this.setupPlan = java.util.Objects.requireNonNull(setupPlan);
        this.seed = seed;
        this.hands = hands;
        this.host = java.util.Objects.requireNonNull(host);
        for (RandomDomain domain : RandomDomain.values()) randomStreams.put(domain, new GameRandom(domain.seed(seed)));
        var economyConfig = matchParameters.economy();
        this.itemSystems = new net.methanium.veiled.game.item.MatchItemSystems(matchId.value(), economyConfig,
            players.size(), players.keySet(), seed, randomStreams.get(RandomDomain.FORENSICS),
            randomStreams.get(RandomDomain.ECONOMY),
            host.photographRepository(matchId.value()));

        this.auditLog = new MatchAuditLog();
        this.auditStore = auditStore;
        this.views = new ViewInvalidation(host.views(this));
        this.presentation = host.presentation(this);
        this.participation = new net.methanium.veiled.game.participation.ParticipationService(this);
        this.abilityExecutor = new AbilityExecutor(this);
        this.effectResolver = new EffectResolver(this);
        this.actions = new ActionEngine(this, abilityExecutor, effectResolver);
        this.collectiveNightActions = new CollectiveNightActionService(this);
        NightResolver nightResolver = new NightResolver(this, abilityExecutor, effectResolver);
        this.nightContinuations = new net.methanium.veiled.game.action.NightContinuationService(this, nightResolver);
        this.statusService = new StatusService(this);
        this.suppressions = new net.methanium.veiled.game.ability.AbilitySuppressionService(this);
        this.meeting = new MeetingController(this);
        this.positions = new PositionController(config, host.movement(), views::publish);
        this.outcome = new SessionOutcome(this);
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
        this.lifecycle = new MatchLifecycleController(this, nightResolver);
        income().routeDailyIncome(selectedRoles::incomeDestination, selectedRoles::incomeTransferred);
        shutdown = new SessionShutdown(this, lifecycle, auditStore, auditLog);
        participants = new SessionParticipants(this, lifecycle, shutdown);
    }

    public GameConfig config() {
        return config;
    }

    public MatchId matchId() { return matchId; }

    public ContentCatalog content() {
        return content;
    }

    public java.util.Set<String> possibleRoleIds() {
        return rosterConfiguration.possibleRoleIds();
    }

    public RosterConfiguration rosterConfiguration() { return rosterConfiguration; }
    public net.methanium.veiled.game.setup.MatchSetupPlan setupPlan() { return setupPlan; }
    public MatchParameters matchParameters() { return matchParameters; }
    public net.methanium.veiled.game.effect.CommittedEffectService committedEffects() { return committedEffects; }
    public RosterCounts publicRosterCounts() { return rosterConfiguration.publicCounts(); }

    public List<RosterScenario> publicRosterScenarios() {
        return publicRosterScenarios;
    }

    public GameRandom random() {
        return random(phase() == MatchPhase.STARTING ? RandomDomain.SETUP_INFORMATION : RandomDomain.NIGHT_RESOLUTION);
    }
    public GameRandom random(RandomDomain domain) { return randomStreams.get(domain); }
    public long seed() { return seed; }

    public MapDefinition map() {
        return map;
    }

    public RuntimePositionPlan runtimePositions() { return host.runtimePositions(); }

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

        if (player == null) throw new IllegalArgumentException("No such player: " + id);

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

    public boolean home(UUID player) {
        var assignment = positionController().assignment(player);
        return phase() == MatchPhase.RETURN_HOME && assignment != null
            && assignment.kind() == net.methanium.veiled.map.PositionKind.HOUSE
            && assignment.lockMode() == net.methanium.veiled.position.PositionLockMode.HARD;
    }

    public List<GamePlayer> players() {
        return List.copyOf(players.values());
    }

    public List<GamePlayer> playersBySeat() {
        return players().stream()
            .sorted(Comparator.comparingInt(GamePlayer::seatIndex).thenComparing(GamePlayer::id))
            .toList();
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
    public net.methanium.veiled.game.admin.AdminResult extendDiscussion(long ticks, net.methanium.veiled.game.admin.AdminActor actor) {
        return lifecycle.extendDiscussion(ticks, actor);
    }

    public long nightMinimumTicksRemaining() { return lifecycle.nightMinimumTicksRemaining(); }
    public net.methanium.veiled.game.action.NightPreparation nightPreparation() { return lifecycle.nightPreparation(); }

    public int round() { return lifecycle.round(); }

    void advanceRound() { lifecycle.advanceRound(); }

    public PositionController positionController() { return positions; }

    public StatusService statuses() { return statusService; }
    public net.methanium.veiled.game.participation.ParticipationService participation() { return participation; }
    public net.methanium.veiled.game.ability.AbilitySuppressionService suppressions() { return suppressions; }

    public InformationService information() { return information; }

    public MatchLedger ledger() { return ledger; }
    public net.methanium.veiled.game.action.NightDeferralService nightDeferrals() { return nightDeferrals; }
    public net.methanium.veiled.game.role.AbsentGoodRoleReservations absentGoodRoles() { return absentGoodRoles; }
    public net.methanium.veiled.game.schedule.MatchSchedule schedule() { return schedule; }
    public net.methanium.veiled.game.meeting.MeetingVoteEffects voteEffects() { return voteEffects; }
    public net.methanium.veiled.game.memory.RuntimeMemory memory() { return memory; }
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
    public CollectiveNightActionService collectiveNightActions() { return collectiveNightActions; }
    public MatchViews views() { return views; }
    public MatchHost host() { return host; }
    public net.methanium.veiled.game.item.MatchItemSystems itemSystems() { return itemSystems; }
    public net.methanium.veiled.game.item.ItemService items() { return itemSystems.items(); }
    public net.methanium.veiled.game.item.ItemApplicationService itemOperations() { return itemSystems.operations(); }
    public net.methanium.veiled.game.item.ItemCustodyService itemCustody() { return itemSystems.custody(); }
    public net.methanium.veiled.game.economy.ShopService shop() { return itemSystems.shop(); }
    public net.methanium.veiled.game.economy.IncomeService income() { return itemSystems.income(); }
    public net.methanium.veiled.game.item.FingerprintService fingerprints() { return itemSystems.fingerprints(); }
    public net.methanium.veiled.game.document.DocumentStore documents() { return itemSystems.documents(); }
    public net.methanium.veiled.game.document.NotebookService notebooks() { return itemSystems.notebooks(); }
    public net.methanium.veiled.game.document.SealService seals() { return itemSystems.seals(); }
    public net.methanium.veiled.game.document.ContractService contracts() { return itemSystems.contracts(); }
    public net.methanium.veiled.game.document.MailService mail() { return itemSystems.mail(); }
    public net.methanium.veiled.game.photography.PhotographyService photography() { return itemSystems.photography(); }

    public net.methanium.veiled.game.item.MorningItemResult beginMorningItems(int day) {
        Map<UUID, Boolean> incomeBonuses = new java.util.HashMap<>();
        for (GamePlayer player : players()) {
            var archetype = player.role().startingDefinition().archetype();
            incomeBonuses.put(player.id(), archetype == net.methanium.veiled.game.role.RoleArchetype.BURDENER
                || archetype == net.methanium.veiled.game.role.RoleArchetype.INSTIGATOR);
        }
        return itemSystems.beginMorning(day, currentTick(), incomeBonuses);
    }

    public boolean phaseDeadlineExpired() { return lifecycle.deadlineExpired(); }
    public boolean finished() { return lifecycle.finished(); }

    public void audit(String type, String data) { auditLog.record(currentTick(), round(), phase(), type, data); }

    public AbilityInstance newAbilityInstance(GamePlayer player, AbilityDefinition definition) {
        return prepareAbilityInstance(player.id(), player.roleGeneration(), player.abilities().size(), definition);
    }

    public AbilityInstance prepareAbilityInstance(UUID player, int generation, int index, AbilityDefinition definition) {
        String id = matchId.value() + ":ability:" + player + ":" + generation + ":" + index + ":" + definition.id();
        return new AbilityInstance(UUID.nameUUIDFromBytes(id.getBytes(java.nio.charset.StandardCharsets.UTF_8)), definition,
            generation);
    }

    public List<net.methanium.veiled.debug.AuditEntry> auditEntries() { return auditLog.entries(); }

    public void saveAudit(java.nio.file.Path path) throws java.io.IOException { auditStore.save(path, auditLog); }

    public PositionAssignment positionFor(UUID id) {
        return positions.assignment(id);
    }

    public String playerName(UUID id) {
        return host.playerName(id);
    }

    public AbilityInstance findAbility(GamePlayer player, UUID abilityInstanceId) {
        return player.abilities().stream()
            .filter(ability -> ability.instanceId().equals(abilityInstanceId))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("No such ability " + abilityInstanceId));
    }

    public void tick(long currentTick) {
        if (participants.awaitingActivation()) return;
        initializeClock(currentTick);
        long matchTick = clock.now();
        if (phase() == MatchPhase.GAME_END) {
            clock.resume(currentTick);
            lifecycle.tick(matchTick);
            return;
        }
        if (paused()) return;
        photography().commitStoredExposures(matchTick);
        photography().expireExposures(matchTick);
        photography().acknowledgeExposureCompletions(
            host.deliverExposureCompletions(this, photography().pendingExposureCompletions()));
        views.mutate(() -> {
            lifecycle.tick(matchTick);
            host.tickNavigation(this);
        });
        photography().acknowledgeChangedPhotographItems(
            host.synchronizeTransformedItems(this, photography().changedPhotographItems()));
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
        for (DeathRecord death : deaths) itemSystems.mail().onCommittedDeath(death.eventId(), death.victim(), round() + 1);
        outcome.onDeathsFinalized(deaths);
        apparentRoles.onDeathsFinalized(deaths);
    }

    public void onPlayerRevived(UUID playerId) { outcome.onPlayerRevived(playerId); }

    public void queueMorningObservation(
        Observation observation
    ) {
        lifecycle.queueMorningObservation(observation);
    }

    public void nominate(UUID nominator, UUID nominee) {
        requirePlayerInputs();
        requireStableResolution();
        requireParticipant(nominator);
        meeting.nominate(nominator, nominee);
    }

    public void callEarlyEnd(UUID caller) {
        requirePlayerInputs();
        requireStableResolution();
        requireParticipant(caller);
        meeting.callEarlyEnd(caller);
    }

    public void selectAbility(UUID actor, UUID abilityInstance, AbilityTarget target) {
        requirePlayerInputs();
        requireStableResolution();
        requireParticipant(actor);
        views.mutate(() -> {
            if (collectiveNightActions.handles(abilityInstance)) {
                collectiveNightActions.select(actor, abilityInstance, target);
                views.publish(actor);
            } else if (actions.select(actor, abilityInstance, target) == net.methanium.veiled.game.action.ActionOutcome.PUBLIC) {
                views.publishAll();
            } else {
                views.publish(actor);
            }
        });
    }

    public void clearNightDecision(UUID actor, UUID abilityInstance) {
        requirePlayerInputs();
        requireStableResolution();
        requireParticipant(actor);
        views.mutate(() -> {
            if (collectiveNightActions.handles(abilityInstance)) collectiveNightActions.clear(actor, abilityInstance);
            else actions.clearNightDecision(actor, abilityInstance);
            views.publish(actor);
        });
    }

    public void skipPhase() {
        views.mutate(lifecycle::skipPhase);
    }

    public void forceCloseNightSelection() {
        lifecycle.forceCloseNightSelection();
        views.publishAll();
    }

    public void passAbility(UUID actor, UUID abilityInstance) {
        requirePlayerInputs();
        requireStableResolution();
        requireParticipant(actor);
        if (collectiveNightActions.handles(abilityInstance)) throw new GameRuleException("ABILITY_REQUIRES_CHOICE");
        views.mutate(() -> {
            actions.passNightAbility(actor, abilityInstance);
            views.publish(actor);
        });
    }

    public void confirmNightResponse(UUID actor, int round, long revision) {
        requirePlayerInputs();
        requireStableResolution();
        requireParticipant(actor);
        views.mutate(() -> nightResponses.confirm(actor, round, revision));
    }

    public void answerPrompt(UUID playerId, UUID promptId, AbilityTarget target) {
        requirePlayerInputs();
        requireParticipant(playerId);
        views.mutate(() -> {
            if (choices.contains(promptId)) {
                choices.confirm(playerId, promptId, target);
                resolutionCoordinator.pump();
            } else promptService.answer(playerId, promptId, target);
            views.publishAll();
        });
    }

    public void skipPrompt(UUID playerId, UUID promptId) {
        requirePlayerInputs();
        requireParticipant(playerId);
        views.mutate(() -> {
            promptService.skip(playerId, promptId);
            views.publishAll();
        });
    }

    void openJournal() {
        journal = host().createJournal(this);
        journal.startOpening();
        journal.writeIntroduction(this);
    }

    public void start() { participants.start(); }
    public void prepareRules() { participants.prepareRules(); }
    public void initializeParticipant(UUID id) { participants.initializeParticipant(id); }
    public void activate() { participants.activate(); }

    void beginInitialNightForTesting(long tick) {
        initializeClock(tick);
        if (journal != null) journal.close();
        journal = MatchJournal.inMemory(this);
        lifecycle.beginInitialNight();
    }

    void beginLaterNightForTesting(long tick) {
        initializeClock(tick);
        lifecycle.advanceRound();
        if (journal != null) journal.close();
        journal = MatchJournal.inMemory(this);
        lifecycle.beginInitialNight();
    }

    void beginFreeDayForTesting(long tick) {
        initializeClock(tick);
        if (journal != null) journal.close();
        journal = MatchJournal.inMemory(this);
        lifecycle.beginFreeDayForTesting(tick);
    }

    void beginMeetingForTesting(long tick) {
        initializeClock(tick);
        if (journal != null) journal.close();
        journal = MatchJournal.inMemory(this);
        lifecycle.beginMeetingForTesting(tick);
    }

    public void restoreMatchState(UUID playerId) { participants.restoreMatchState(playerId); }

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
    public AbilityResolution executeTriggered(AbilityIntent intent, GameEvent event,
            net.methanium.veiled.game.history.ActionExecutionId execution) {
        return abilityExecutor.execute(intent, event, execution);
    }

    public void applyAbilityResolutions(List<AbilityResolution> results) {
        applyAbilityResolutions(results, DeathCause.ABILITY);
    }

    public void applyAbilityResolutions(List<AbilityResolution> results, DeathCause cause) {
        if (resolutionCoordinator.status() == net.methanium.veiled.game.resolution.ResolutionStatus.FAILED) {
            throw new GameRuleException("RESOLUTION_FAILED");
        }
        views.mutate(() -> {
            resolutionCoordinator.enqueueResolutions(results, cause);
            resolutionCoordinator.pump();
        });
    }

    public boolean shopMutationsAllowed(UUID playerId, boolean physicalAccess) {
        return physicalAccess && findPlayer(playerId) != null && !paused() && !finished() && !resolution().evaluating()
            && resolution().status() != net.methanium.veiled.game.resolution.ResolutionStatus.FAILED
            && phase() != MatchPhase.STARTING && phase() != MatchPhase.GAME_END;
    }

    public net.methanium.veiled.game.economy.ShopReceipt placeShopOrder(UUID playerId, UUID requestId,
            String productId, int expectedPrice, boolean physicalAccess) {
        if (!shopMutationsAllowed(playerId, physicalAccess)) throw new net.methanium.veiled.game.economy.ShopPurchaseException(
            net.methanium.veiled.game.economy.ShopFailureCode.SHOP_UNAVAILABLE);
        return shop().placeOrder(playerId, requestId, productId, round(), true, expectedPrice);
    }

    public net.methanium.veiled.game.economy.ShopReceipt cancelShopOrder(UUID playerId, UUID orderId, boolean physicalAccess) {
        if (!shopMutationsAllowed(playerId, physicalAccess)) throw new net.methanium.veiled.game.economy.ShopPurchaseException(
            net.methanium.veiled.game.economy.ShopFailureCode.SHOP_UNAVAILABLE);
        return shop().cancelOrder(playerId, orderId);
    }

    public void resetAbilityUses(UseResetPolicy policy) {
        for (GamePlayer player : players()) {
            if (!player.alive()) continue;
            for (AbilityInstance ability : player.abilities()) {
                if (ability.definition().resetPolicy() == policy) ability.resetUses();
            }
        }
    }

    public boolean checkWinConditions() { return outcome.checkWinConditions(); }
    public net.methanium.veiled.game.win.WinConditionEvaluator winConditions() { return outcome.winConditions(); }

    public GameOutcome outcome() { return outcome.outcome(); }
    public net.methanium.veiled.game.win.WinDecision committedWinDecision() { return outcome.committedDecision(); }
    public net.methanium.veiled.recap.model.MatchRecap sealedRecap() { return sealedRecap; }
    private boolean recapHistoryFailed;
    public boolean recapHistoryFailed() { return recapHistoryFailed; }
    public void sealRecapHistory() {
        if (sealedRecap != null) { outcome.prepareNarrative(sealedRecap); return; }
        if (phase() != MatchPhase.GAME_END) throw new IllegalStateException("Cannot seal recap before match end");
        if (outcome() != null && !resolution().stable())
            throw new IllegalStateException("Recap requested before stable finalisation");
        try {
            sealedRecap = new net.methanium.veiled.recap.MatchRecapProjector().project(this);
        } catch (RuntimeException exception) {
            recapHistoryFailed = true;
            sealedRecap = new net.methanium.veiled.recap.MatchRecapProjector().summary(this);
            net.methanium.veiled.Veiled.LOGGER.error("Could not project recap history for match {}. The committed result remains available.",
                matchId(), exception);
        }
        outcome.prepareNarrative(sealedRecap);
    }
    boolean narrativePending() { return outcome.narrativePending(); }
    net.methanium.veiled.journal.PendingNarrativeWrite detachNarrativeWrite() { return outcome.detachNarrativeWrite(); }

    public void onResolutionStable() {
        outcome.announcePublicDeaths();
        if (phase() == MatchPhase.GAME_END) return;
        if (phase() == MatchPhase.NIGHT_SELECTION) {
            views.publishAll();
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
        return executePlayerRecord(playerId) != null;
    }

    public net.methanium.veiled.game.history.ExecutionRecord executePlayerRecord(UUID playerId) {
        return executePlayerRecord(playerId, null);
    }

    public net.methanium.veiled.game.history.ExecutionRecord executePlayerRecord(UUID playerId, Long nominationId) {
        var resolution = executionService.execute(
            new net.methanium.veiled.game.action.ExecutionEffect(playerId, playerId, true, nominationId));
        var records = resolution.deaths();
        var execution = resolution.execution();
        if (execution != null) {
            resolutionCoordinator.enqueueBatch(net.methanium.veiled.game.event.GameEvents.forDeaths(records));
        }
        resolutionCoordinator.pump();
        audit("execution", playerId.toString());
        return execution;
    }

    public void announceDeaths() { outcome.announceDeaths(); }

    public void recordPublicDeclaration(net.methanium.veiled.game.action.PublicNoticeEffect notice) {
        outcome.recordPublicDeclaration(notice);
    }

    public List<net.methanium.veiled.game.presentation.PublicDeclaration> publicDeclarations() {
        return outcome.publicDeclarations();
    }

    public List<net.methanium.veiled.game.presentation.PublicDeathAnnouncement> publicDeathAnnouncements() {
        return outcome.publicDeathAnnouncements();
    }

    private void requireStableResolution() {
        if (!resolutionCoordinator.stable()) throw new GameRuleException("RESOLUTION_UNSETTLED");
    }

    public ShutdownProgress attemptShutdown() { return shutdown.attemptShutdown(); }
    public DetachedMatchCleanup detachedShutdownCleanup() { return shutdown.detachedCleanup(); }

    public void shutdown() { shutdown.shutdown(); }

    public boolean readyForWorldRelease() { return shutdown.readyForWorldRelease(); }

    public boolean ancillaryShutdownComplete() { return shutdown.ancillaryShutdownComplete(); }

    public List<String> pendingAncillaryShutdownSteps() { return shutdown.pendingAncillaryShutdownSteps(); }

    public boolean shutdownComplete() { return shutdown.shutdownComplete(); }

}
