package net.methanium.veiled.game.session.state;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.game.mechanics.death.life.*;
import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.win.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.knowledge.information.grimoire.*;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.contract.*;
import net.methanium.veiled.game.session.lifecycle.*;
import net.methanium.veiled.game.session.random.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.debug.MatchAuditLog;
import net.methanium.veiled.game.history.output.MatchHistoryOutput;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.ActionEngine;
import net.methanium.veiled.game.mechanics.action.night.CollectiveNightActionService;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.EffectResolver;
import net.methanium.veiled.game.mechanics.action.resolution.NightResolver;
import net.methanium.veiled.game.mechanics.event.GameEventBus;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.resolution.RuleResolutionCoordinator;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;
import net.methanium.veiled.game.knowledge.information.delivery.InformationService;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationService;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicRoleDomain;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.mechanics.meeting.MeetingController;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.participant.player.SeatService;
import net.methanium.veiled.game.mechanics.prompt.PromptService;
import net.methanium.veiled.game.content.role.transition.RoleService;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.methanium.veiled.game.content.role.roster.search.PreparedPublicRoster;
import net.methanium.veiled.game.content.role.roster.search.RosterAnalysisService;
import net.methanium.veiled.game.content.role.roster.model.RosterScenario;
import net.methanium.veiled.game.content.role.transition.RoleKnowledgeService;
import net.methanium.veiled.game.mechanics.status.StatusService;
import net.methanium.veiled.position.PositionController;
import net.methanium.veiled.position.PositionAssignment;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.game.mechanics.meeting.HandStateService;

public final class GameSession {
    private final MatchId matchId;
    private final net.methanium.veiled.game.participant.admin.MatchClock clock = new net.methanium.veiled.game.participant.admin.MatchClock();
    private long sampledServerTick;
    public boolean paused() { return clock.paused(); }
    public void initializeClock(long tick) {
        if (!clock.initialized()) clock.initialize(tick);
        lifecycle.initializeTick(clock.sample(tick));
        sampledServerTick = tick;
    }
    public boolean canPause() {
        return !finished() && resolution().stable()
            && resolution().status() == net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.STABLE && (phase() == MatchPhase.FREE_DAY
            || phase() == MatchPhase.NIGHT_SELECTION && !actions.inputsFrozen()
            || phase() == MatchPhase.MEETING && meeting.state() == MeetingState.DISCUSSION);
    }
    public net.methanium.veiled.game.participant.admin.AdminResult setPaused(boolean paused, long tick,
            net.methanium.veiled.game.participant.admin.AdminActor actor) {
        host.requireOwnerThread();
        if (paused == paused()) {
            initializeClock(tick);
            return net.methanium.veiled.game.participant.admin.AdminResult.unchanged("pause_unchanged");
        }
        if (paused && !canPause()) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.LOCKED, "pause_boundary_required");
        if (paused) clock.pause(tick);
        else clock.resume(tick);
        sampledServerTick = tick;
        lifecycle.initializeTick(clock.now());
        audit(paused ? "admin_pause" : "admin_resume", actor.toString());
        views.publishAll();
        return net.methanium.veiled.game.participant.admin.AdminResult.applied(paused ? "match_paused" : "match_resumed");
    }
    public void leavePauseForGameEnd() {
        if (clock.initialized() && paused()) {
            clock.resume(sampledServerTick);
            lifecycle.initializeTick(clock.now());
        }
    }
    public void requirePlayerInputs() {
        host.requireOwnerThread();
        if (paused()) throw new GameRuleException("MATCH_PAUSED");
        if (resolution().evaluating()) throw new GameRuleException("RESOLUTION_PENDING");
        if (resolution().status() == net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.FAILED)
            throw new GameRuleException("RESOLUTION_FAILED");
    }
    private final ContentCatalog content;
    private final RosterConfiguration rosterConfiguration;
    private final PreparedPublicRoster publicRoster;
    private final MatchParameters matchParameters;
    private final SessionRoleSystems roleSystems;
    private final net.methanium.veiled.game.mechanics.effect.CommittedEffectService committedEffects;
    private final List<RosterScenario> publicRosterScenarios;
    private final GameConfig config;
    private final MatchMap map;

    private final Map<UUID, GamePlayer> players;
    private final List<GamePlayer> participantsInJoinOrder;
    private final SeatOrder seatOrder;

    private final ActionEngine actions;
    private final CollectiveNightActionService collectiveNightActions;
    private final StatusService statusService;
    private final net.methanium.veiled.game.mechanics.ability.availability.AbilitySuppressionService suppressions;
    private final MeetingController meeting;
    private final PositionController positions;
    private final SessionOutcome outcome;
    private final SessionOutputs outputs;
    private final AbilityExecutor abilityExecutor;
    private final EffectResolver effectResolver;
    private final InformationService information;
    private final GameEventBus events;
    private final MatchAuditLog auditLog;
    private final MatchAuditOutput auditStore;
    private MatchHistoryOutput journal;
    private final MatchLedger ledger = new MatchLedger();
    private final net.methanium.veiled.game.mechanics.action.resolution.ActionExecutionTracker actionExecutions =
        new net.methanium.veiled.game.mechanics.action.resolution.ActionExecutionTracker(ledger);
    private final net.methanium.veiled.game.participant.admin.AdminDecisionProvenance adminDecisionProvenance;
    private final net.methanium.veiled.game.participant.admin.AdminDecisionService adminDecisions;
    public net.methanium.veiled.game.participant.admin.AdminDecisionProvenance adminDecisionProvenance() { return adminDecisionProvenance; }
    public net.methanium.veiled.game.participant.admin.AdminDecisionService adminDecisions() { return adminDecisions; }
    public net.methanium.veiled.game.participant.admin.AdminRoleService adminRoles() { return roleSystems.adminRoles; }
    public boolean supportsRoleAcquisition(String roleId) { return roleSystems.acquisitions.supports(roleId); }
    public net.methanium.veiled.game.content.role.transition.RoleAcquisitionService roleAcquisitions() { return roleSystems.acquisitions; }
    private final net.methanium.veiled.game.history.query.HouseEntryService houseEntries;
    public net.methanium.veiled.game.history.query.HouseEntryService houseEntries() { return houseEntries; }
    public net.methanium.veiled.game.content.core.roles.state.SelectedRoleState selectedRoles() { return roleSystems.selectedRoles; }
    public net.methanium.veiled.game.knowledge.information.lunatic.LunaticObservationService lunaticObservations() { return roleSystems.lunaticObservations; }
    private final net.methanium.veiled.game.mechanics.action.night.NightResponseService nightResponses;
    public net.methanium.veiled.game.mechanics.action.night.NightResponseService nightResponses() { return nightResponses; }
    public net.methanium.veiled.game.content.role.transition.RoleTransitionService roleTransitions() { return roleSystems.roleTransitions; }
    public net.methanium.veiled.game.content.role.apparent.ApparentRoleService apparentRoles() { return roleSystems.apparentRoles; }
    private final net.methanium.veiled.game.mechanics.action.night.NightContinuationService nightContinuations;
    public net.methanium.veiled.game.mechanics.action.night.NightContinuationService nightContinuations() { return nightContinuations; }
    private final net.methanium.veiled.game.mechanics.action.night.NightDeferralService nightDeferrals;
    private final net.methanium.veiled.game.mechanics.schedule.MatchSchedule schedule;
    private final net.methanium.veiled.game.mechanics.meeting.MeetingVoteEffects voteEffects;
    private final net.methanium.veiled.game.knowledge.memory.RuntimeMemory memory = new net.methanium.veiled.game.knowledge.memory.RuntimeMemory();
    private final DeathService deathService;
    private final LifeService lifeService;
    private final ExecutionService executionService;
    private final RoleService roleService;
    private final SeatService seatService;
    private final GrimoireService grimoireService;
    private final RegistrationService registrationService;
    private final PromptService promptService;
    private final net.methanium.veiled.game.mechanics.choice.DeferredChoiceService choices;
    public net.methanium.veiled.game.mechanics.choice.DeferredChoiceService choices() { return choices; }
    private final RuleResolutionCoordinator resolutionCoordinator;
    private final ViewInvalidation views;
    private final MatchHost host;
    private final SessionShutdown shutdown;
    private final SessionParticipants participants;
    private final SessionPlayerActions playerActions;
    private final MatchLifecycleController lifecycle;
    private final MatchRandomStreams randomStreams;
    private final long seed;
    private final HandStateService hands;
    private final MatchPresentation presentation;
    private final net.methanium.veiled.game.participant.participation.ParticipationService participation;
    private final net.methanium.veiled.game.items.item.MatchItemSystems itemSystems;

    private final RoleRoster roster;
    private final net.methanium.veiled.game.content.setup.MatchSetupPlan setupPlan;

    public GameSession(MatchId matchId, MatchHost host, GameConfig config, RosterConfiguration rosterConfiguration,
            MatchMap map, Map<UUID, GamePlayer> players, RoleRoster preparedRoster, long seed,
            HandStateService hands, MatchAuditOutput auditStore, ContentCatalog content) {
        this(matchId, host, config, rosterConfiguration, map, players, preparedRoster, seed, hands, auditStore,
            content, net.methanium.veiled.game.content.setup.MatchSetupPlan.empty());
    }

    public GameSession(MatchId matchId, MatchHost host, GameConfig config, RosterConfiguration rosterConfiguration,
            MatchMap map, Map<UUID, GamePlayer> players, RoleRoster preparedRoster, long seed,
            HandStateService hands, MatchAuditOutput auditStore, ContentCatalog content,
            net.methanium.veiled.game.content.setup.MatchSetupPlan setupPlan) {
        this(matchId, host, config, rosterConfiguration, map, players, preparedRoster, seed, hands, auditStore, content,
            setupPlan, PreparedPublicRoster.capture(content, rosterConfiguration, players.size(),
                new RosterAnalysisService(new RosterPlanner(content))));
    }

    public GameSession(MatchId matchId, MatchHost host, GameConfig config, RosterConfiguration rosterConfiguration,
            MatchMap map, Map<UUID, GamePlayer> players, RoleRoster preparedRoster, long seed,
            HandStateService hands, MatchAuditOutput auditStore, ContentCatalog content,
            net.methanium.veiled.game.content.setup.MatchSetupPlan setupPlan, PreparedPublicRoster publicRoster) {
        publicRoster.requireInputs(content, rosterConfiguration, players.size());
        this.matchId = java.util.Objects.requireNonNull(matchId);
        this.content = java.util.Objects.requireNonNull(content);
        this.rosterConfiguration = java.util.Objects.requireNonNull(rosterConfiguration);
        this.publicRoster = publicRoster;
        this.config = config;
        this.map = map;
        this.players = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(java.util.Objects.requireNonNull(players)));
        this.participantsInJoinOrder = List.copyOf(this.players.values());
        this.seatOrder = new SeatOrder(participantsInJoinOrder);
        this.roster = preparedRoster;
        this.setupPlan = java.util.Objects.requireNonNull(setupPlan);
        this.seed = seed;
        this.hands = hands;
        this.host = java.util.Objects.requireNonNull(host);
        var assembly = SessionAssembly.prepare(matchId, config, rosterConfiguration, this.players, seed, host, publicRoster.scenarios());
        this.matchParameters = assembly.parameters();
        this.publicRosterScenarios = assembly.scenarios();
        this.randomStreams = assembly.random();
        this.itemSystems = assembly.items();
        this.committedEffects = new net.methanium.veiled.game.mechanics.effect.CommittedEffectService(this);

        this.auditLog = new MatchAuditLog();
        this.auditStore = auditStore;
        this.roleSystems = new SessionRoleSystems(this);
        this.adminDecisionProvenance = new net.methanium.veiled.game.participant.admin.AdminDecisionProvenance(this);
        this.adminDecisions = new net.methanium.veiled.game.participant.admin.AdminDecisionService(this);
        this.houseEntries = new net.methanium.veiled.game.history.query.HouseEntryService(this);
        this.nightResponses = new net.methanium.veiled.game.mechanics.action.night.NightResponseService(this::phase, player -> views().publish(player));
        this.nightDeferrals = new net.methanium.veiled.game.mechanics.action.night.NightDeferralService(this);
        this.schedule = new net.methanium.veiled.game.mechanics.schedule.MatchSchedule(this);
        this.voteEffects = new net.methanium.veiled.game.mechanics.meeting.MeetingVoteEffects(this);
        this.choices = new net.methanium.veiled.game.mechanics.choice.DeferredChoiceService(this);
        this.playerActions = new SessionPlayerActions(this);
        this.participation = new net.methanium.veiled.game.participant.participation.ParticipationService(this);
        this.abilityExecutor = new AbilityExecutor(this);
        this.effectResolver = new EffectResolver(this);
        this.actions = new ActionEngine(this, abilityExecutor, effectResolver);
        this.collectiveNightActions = new CollectiveNightActionService(this);
        NightResolver nightResolver = new NightResolver(this, abilityExecutor, effectResolver);
        this.nightContinuations = new net.methanium.veiled.game.mechanics.action.night.NightContinuationService(this, nightResolver);
        this.statusService = new StatusService(this);
        this.suppressions = new net.methanium.veiled.game.mechanics.ability.availability.AbilitySuppressionService(this);
        this.meeting = new MeetingController(this);
        this.positions = new PositionController(host.movement(), player -> views().publish(player));
        this.outcome = new SessionOutcome(this);
        this.outputs = new SessionOutputs(this);
        this.information = new InformationService(this);
        this.events = new GameEventBus(this, abilityExecutor);
        this.deathService = new DeathService(this);
        this.lifeService = new LifeService(this);
        this.executionService = new ExecutionService(this);
        this.roleService = new RoleService(this);
        this.seatService = new SeatService(this);
        this.grimoireService = new GrimoireService(this);
        this.registrationService = new RegistrationService(this);
        this.promptService = new PromptService(this, abilityExecutor);
        this.resolutionCoordinator = new RuleResolutionCoordinator(this);
        this.lifecycle = new MatchLifecycleController(this, nightResolver);
        income().routeDailyIncome(roleSystems.selectedRoles::incomeDestination, roleSystems.selectedRoles::incomeTransferred);
        shutdown = new SessionShutdown(this, lifecycle, auditStore, auditLog);
        participants = new SessionParticipants(this, lifecycle, shutdown);
        this.views = new ViewInvalidation(host.views(this));
        this.presentation = host.presentation(this);
    }

    public GameConfig config() {
        return config;
    }

    public MatchId matchId() { return matchId; }

    public ContentCatalog content() {
        return content;
    }

    public PreparedPublicRoster publicRoster() { return publicRoster; }
    public PublicRoleDomain publicRoleDomain() { return publicRoster.domain(); }
    public java.util.Set<String> publicReachableRoleIds() { return publicRoleDomain().membership(); }

    /** Roles eligible for starting allocation. */
    public java.util.Set<String> possibleRoleIds() {
        return rosterConfiguration.possibleRoleIds();
    }

    public RosterConfiguration rosterConfiguration() { return rosterConfiguration; }
    public net.methanium.veiled.game.content.setup.MatchSetupPlan setupPlan() { return setupPlan; }
    public MatchParameters matchParameters() { return matchParameters; }
    public net.methanium.veiled.game.mechanics.effect.CommittedEffectService committedEffects() { return committedEffects; }
    public RosterCounts publicRosterCounts() { return rosterConfiguration.publicCounts(); }

    public List<RosterScenario> publicRosterScenarios() {
        return publicRosterScenarios;
    }

    public GameRandom random() {
        return random(phase() == MatchPhase.STARTING ? RandomDomain.SETUP_INFORMATION : RandomDomain.NIGHT_RESOLUTION);
    }
    public GameRandom random(RandomDomain domain) { return randomStreams.stream(domain); }
    public long seed() { return seed; }

    public MatchMap map() {
        return map;
    }

    public RuntimePositionPlan runtimePositions() { return host.runtimePositions(); }

    public net.methanium.veiled.map.model.position.PlayerSlot slot(GamePlayer player) {
        return SessionParticipants.slot(map, player);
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

    public net.methanium.veiled.game.mechanics.meeting.HandState handState(UUID player) {
        return hands.get(player);
    }

    public boolean home(UUID player) {
        var assignment = positionController().assignment(player);
        return phase() == MatchPhase.RETURN_HOME && assignment != null
            && assignment.kind() == net.methanium.veiled.map.model.position.PositionKind.HOUSE
            && assignment.constraint() instanceof net.methanium.veiled.position.PositionConstraint.Room && positions.containmentActive(player);
    }

    public List<GamePlayer> players() {
        return participantsInJoinOrder;
    }

    public List<GamePlayer.View> participantViews() { return participants.views(); }

    public List<GamePlayer> playersBySeat() {
        return seatOrder.current();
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
    public net.methanium.veiled.game.participant.admin.AdminResult extendDiscussion(long ticks, net.methanium.veiled.game.participant.admin.AdminActor actor) {
        return lifecycle.extendDiscussion(ticks, actor);
    }

    public long nightMinimumTicksRemaining() { return lifecycle.nightMinimumTicksRemaining(); }
    public net.methanium.veiled.game.mechanics.action.night.NightPreparation nightPreparation() { return lifecycle.nightPreparation(); }

    public int round() { return lifecycle.round(); }

    void advanceRound() { lifecycle.advanceRound(); }

    public PositionController positionController() { return positions; }

    public StatusService statuses() { return statusService; }
    public net.methanium.veiled.game.participant.participation.ParticipationService participation() { return participation; }
    public net.methanium.veiled.game.mechanics.ability.availability.AbilitySuppressionService suppressions() { return suppressions; }

    public InformationService information() { return information; }

    public MatchLedger ledger() { return ledger; }
    public net.methanium.veiled.game.mechanics.action.resolution.ActionExecutionTracker actionExecutions() { return actionExecutions; }
    public net.methanium.veiled.game.mechanics.action.night.NightDeferralService nightDeferrals() { return nightDeferrals; }
    public net.methanium.veiled.game.content.role.transition.AbsentGoodRoleReservations absentGoodRoles() { return roleSystems.absentGoodRoles; }
    public net.methanium.veiled.game.mechanics.schedule.MatchSchedule schedule() { return schedule; }
    public net.methanium.veiled.game.mechanics.meeting.MeetingVoteEffects voteEffects() { return voteEffects; }
    public net.methanium.veiled.game.knowledge.memory.RuntimeMemory memory() { return memory; }
    public MatchHistoryOutput journal() { return journal; }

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
    public net.methanium.veiled.game.items.item.MatchItemSystems itemSystems() { return itemSystems; }
    public net.methanium.veiled.game.items.item.transaction.ItemService items() { return itemSystems.items(); }
    public net.methanium.veiled.game.items.item.ItemApplicationService itemOperations() { return itemSystems.operations(); }
    public net.methanium.veiled.game.items.economy.ShopService shop() { return itemSystems.shop(); }
    public net.methanium.veiled.game.items.economy.IncomeService income() { return itemSystems.income(); }
    public net.methanium.veiled.game.items.item.FingerprintService fingerprints() { return itemSystems.fingerprints(); }
    public net.methanium.veiled.game.items.document.DocumentStore documents() { return itemSystems.documents(); }
    public net.methanium.veiled.game.items.document.NotebookService notebooks() { return itemSystems.notebooks(); }
    public net.methanium.veiled.game.items.document.SealService seals() { return itemSystems.seals(); }
    public net.methanium.veiled.game.items.document.ContractService contracts() { return itemSystems.contracts(); }
    public net.methanium.veiled.game.items.document.MailService mail() { return itemSystems.mail(); }
    public net.methanium.veiled.game.items.photography.PhotographyService photography() { return itemSystems.photography(); }

    public net.methanium.veiled.game.items.item.model.MorningItemResult beginMorningItems(int day) {
        return SessionSystems.beginMorningItems(this, itemSystems, day);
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

    public MatchAuditOutput auditStore() { return auditStore; }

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
        host.requireOwnerThread();
        if (participants.awaitingActivation()) return;
        advanceTerminalPreparation(currentTick);
        if (phase() == MatchPhase.GAME_END) { advanceGameEndClock(currentTick); return; }
        initializeClock(currentTick);
        long matchTick = clock.now();
        if (paused()) return;
        itemSystems.settleExposures(this, matchTick);
        views.mutate(() -> {
            lifecycle.tick(matchTick);
            host.tickMatchAdapters(this);
            resolution().publishProgress();
        });
        SessionSystems.finishItemTick(this, itemSystems, matchTick);
    }

    public void advanceGameEndClock(long currentTick) { lifecycle.advanceGameEndClock(clock, currentTick, participants.awaitingActivation()); }
    public void advanceTerminalPreparation(long tick) { lifecycle.advanceTerminalPreparation(tick); }
    public boolean prepareRelease(long serverTick, java.util.function.BooleanSupplier shutdownAllowance) {
        return shutdown.prepareRelease(serverTick, shutdownAllowance);
    }
    public long sampledServerTick() { return sampledServerTick; }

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
        roleSystems.apparentRoles.onDeathsFinalized(deaths);
    }

    public void onPlayerRevived(UUID playerId) { outcome.onPlayerRevived(playerId); }

    public void queueMorningObservation(
        Observation observation
    ) {
        lifecycle.queueMorningObservation(observation);
    }

    public void nominate(UUID nominator, UUID nominee) { playerActions.nominate(nominator, nominee); }

    public void callEarlyEnd(UUID caller) { playerActions.callEarlyEnd(caller); }

    public void selectAbility(UUID actor, UUID abilityInstance, AbilityTarget target) { playerActions.selectAbility(actor, abilityInstance, target); }

    public void clearNightDecision(UUID actor, UUID abilityInstance) { playerActions.clearNightDecision(actor, abilityInstance); }

    public net.methanium.veiled.game.participant.admin.AdminResult skipPhase(net.methanium.veiled.game.participant.admin.AdminActor actor) {
        return lifecycle.skipPhase(actor);
    }

    public void closeReadyNightForAdministration() { lifecycle.closeReadyNightForAdministration(); }

    public void forceCloseNightSelection() {
        lifecycle.forceCloseNightSelection();
        views.publishAll();
    }

    public void passAbility(UUID actor, UUID abilityInstance) { playerActions.passAbility(actor, abilityInstance); }

    public SessionPlayerActions playerActions() { return playerActions; }

    public void answerPrompt(UUID playerId, UUID promptId, AbilityTarget target) { playerActions.answerPrompt(playerId, promptId, target); }

    public void skipPrompt(UUID playerId, UUID promptId) { playerActions.skipPrompt(playerId, promptId); }

    void openJournal() {
        journal = host().createJournal(this);
        host().openJournal(this, journal);
    }

    public void start() { participants.start(); }
    public void prepareRules() { participants.prepareRules(); }
    public void initializeParticipant(UUID id) { participants.initializeParticipant(id); }
    public void activate() { participants.activate(); }

    private void resetTestJournal() {
        if (journal != null) journal.close();
        journal = net.methanium.veiled.game.history.output.MatchHistoryOutput.NONE;
    }

    void beginInitialNightForTesting(long tick) {
        initializeClock(tick);
        resetTestJournal();
        lifecycle.beginInitialNight();
    }

    void beginLaterNightForTesting(long tick) {
        initializeClock(tick);
        lifecycle.advanceRound();
        resetTestJournal();
        lifecycle.beginInitialNight();
    }

    void beginFreeDayForTesting(long tick) {
        initializeClock(tick);
        resetTestJournal();
        lifecycle.beginFreeDayForTesting(tick);
    }

    void beginMeetingForTesting(long tick) {
        initializeClock(tick);
        resetTestJournal();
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
    public void applyAbilityResolutions(List<AbilityResolution> results) {
        applyAbilityResolutions(results, DeathCause.ABILITY);
    }

    public void applyAbilityResolutions(List<AbilityResolution> results, DeathCause cause) {
        if (resolutionCoordinator.status() == net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.FAILED) {
            throw new GameRuleException("RESOLUTION_FAILED");
        }
        views.mutate(() -> {
            resolutionCoordinator.enqueueResolutions(results, cause);
            resolutionCoordinator.pump();
        });
    }

    public void resetAbilityUses(UseResetPolicy policy) {
        SessionSystems.resetAbilityUses(players(), policy);
    }

    public boolean checkWinConditions() { return outcome.checkWinConditions(); }
    public net.methanium.veiled.game.mechanics.win.rules.WinConditionEvaluator winConditions() { return outcome.winConditions(); }

    public GameOutcome outcome() { return outcome.outcome(); }
    public net.methanium.veiled.game.mechanics.win.model.WinDecision committedWinDecision() { return outcome.committedDecision(); }
    public boolean historySealed() { return outputs.historySealed(); }
    boolean historyHandoffPrepared() { return outputs.handoffPrepared(); }
    public net.methanium.veiled.game.history.output.FinalHistorySnapshot historySnapshot() { return outputs.historySnapshot(); }
    public net.methanium.veiled.game.session.ending.MatchEndState matchEnd() { return outputs.matchEnd(); }
    public void sealRecapHistory() { outputs.sealRecapHistory(); }
    boolean narrativePending() { return outputs.narrativePending(); }
    net.methanium.veiled.game.history.output.DetachedHistoryWork detachNarrativeWrite() { return outputs.detachNarrativeWrite(); }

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

    public net.methanium.veiled.game.history.life.ExecutionRecord executePlayerRecord(UUID playerId) {
        return executePlayerRecord(playerId, null);
    }

    public net.methanium.veiled.game.history.life.ExecutionRecord executePlayerRecord(UUID playerId, Long nominationId) {
        var resolution = executionService.execute(
            new net.methanium.veiled.game.mechanics.action.effect.life.ExecutionEffect(playerId, playerId, true, nominationId));
        var records = resolution.deaths();
        var execution = resolution.execution();
        if (execution != null) {
            resolutionCoordinator.enqueueBatch(net.methanium.veiled.game.mechanics.event.GameEvents.forDeaths(records));
        }
        resolutionCoordinator.pump();
        audit("execution", playerId.toString());
        return execution;
    }

    public void discloseDeathToOwner(UUID owner, net.methanium.veiled.game.mechanics.death.model.DeathEventId death) { outcome.discloseDeathToOwner(owner, death); }
    public void announceDeaths() { outcome.announceDeaths(); }

    public void recordPublicDeclaration(net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect notice) {
        ledger.publicDeclaration(round(), notice);
    }

    public List<net.methanium.veiled.game.knowledge.presentation.PublicDeclaration> publicDeclarations() {
        return ledger.publicDeclarations();
    }

    public List<net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement> publicDeathAnnouncements() {
        return outcome.publicDeathAnnouncements();
    }

    public ShutdownProgress attemptShutdown() { return shutdown.attemptShutdown(); }
    public ShutdownProgress attemptShutdown(java.util.function.BooleanSupplier mayStartParticipant) {
        return shutdown.attemptShutdown(mayStartParticipant);
    }
    public DetachedMatchCleanup detachedShutdownCleanup() { return shutdown.detachedCleanup(); }

    public void shutdown() { shutdown.shutdown(); }

    public boolean readyForWorldRelease() { return shutdown.readyForWorldRelease(); }


    public List<String> pendingAncillaryShutdownSteps() { return shutdown.pendingAncillaryShutdownSteps(); }


}
