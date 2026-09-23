package net.methanium.veiled.game;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.debug.MatchAuditLog;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilityRegistry;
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
import net.methanium.veiled.game.information.registration.RegistrationService;
import net.methanium.veiled.game.history.ExecutionRecord;
import net.methanium.veiled.game.history.MatchHistory;
import net.methanium.veiled.game.history.MeetingRecord;
import net.methanium.veiled.game.meeting.MeetingController;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.player.SeatService;
import net.methanium.veiled.game.prompt.PromptService;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RoleService;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RoleKnowledgeService;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.win.WinConditionEvaluator;
import net.methanium.veiled.game.role.RosterAllocator;
import net.methanium.veiled.game.status.StatusService;
import net.methanium.veiled.game.status.StatusExpiry;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.position.PositionController;
import net.methanium.veiled.position.PositionAssignment;
import net.methanium.veiled.position.PositionTiming;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.map.ExistingLevelWorldManager;
import net.methanium.veiled.map.WorldManager;
import net.methanium.veiled.network.PlayerViewService;
import net.methanium.veiled.game.presentation.GamePresentation;
import net.methanium.veiled.network.payload.GameViewPayload;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.server.InventoryPolicy;
import net.methanium.veiled.server.VeiledInventoryPolicy;
import net.methanium.veiled.server.MinecraftPlayerAdapter;
import net.methanium.veiled.server.GameRuleException;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.HandStateService;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import com.google.gson.Gson;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class GameSession {
    private final MinecraftServer server;
    private final GameConfig config;
    private final MapDefinition map;
    private final ArchetypePreset publicPreset;

    private final Map<
        UUID,
        GamePlayer
    > players;

    private final PhaseController phases;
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
    private final MatchHistory history = new MatchHistory();
    private final DeathService deathService;
    private final LifeService lifeService;
    private final ExecutionService executionService;
    private final RoleService roleService;
    private final SeatService seatService;
    private final GrimoireService grimoireService;
    private final RegistrationService registrationService;
    private final PromptService promptService;
    private final RuleResolutionCoordinator resolutionCoordinator;
    private final PlayerViewService viewService = new PlayerViewService();
    private final GameRandom random;
    private final long seed;
    private final HandStateService hands;
    private final GamePresentation presentation;
    private final WorldManager worldManager;

    private RoleRoster roster;

    private final List<Observation>
        queuedMorningObservations = new ArrayList<>();

    private long currentTick;

    private long nightMinimumEndTick;
    private long nightMaximumEndTick;
    private long returnHomeArrivalDeadline;

    private int round = 1;

    private GameOutcome outcome;

    public GameSession(
        MinecraftServer server,
        GameConfig config,
        ArchetypePreset publicPreset,
        MapDefinition map,
        Map<UUID, GamePlayer> players,
        RoleRoster preparedRoster
    ) {
        this(server, config, publicPreset, map, players, preparedRoster, 0L);
    }

    public GameSession(
        MinecraftServer server,
        GameConfig config,
        ArchetypePreset publicPreset,
        MapDefinition map,
        Map<UUID, GamePlayer> players,
        RoleRoster preparedRoster,
        long seed
    ) {
        this(server, config, publicPreset, map, players, preparedRoster, seed, new HandStateService(),
            new ExistingLevelWorldManager(server));
    }

    public GameSession(
        MinecraftServer server,
        GameConfig config,
        ArchetypePreset publicPreset,
        MapDefinition map,
        Map<UUID, GamePlayer> players,
        RoleRoster preparedRoster,
        long seed,
        HandStateService hands
    ) {
        this(server, config, publicPreset, map, players, preparedRoster, seed, hands,
            new ExistingLevelWorldManager(server));
    }

    public GameSession(
        MinecraftServer server,
        GameConfig config,
        ArchetypePreset publicPreset,
        MapDefinition map,
        Map<UUID, GamePlayer> players,
        RoleRoster preparedRoster,
        long seed,
        HandStateService hands,
        WorldManager worldManager
    ) {
        this.server = server;
        this.config = config;
        this.publicPreset = publicPreset;
        this.map = map;
        this.players = players;
        this.roster = preparedRoster;
        this.seed = seed;
        this.hands = hands;
        this.presentation = new GamePresentation(this, server);
        this.worldManager = java.util.Objects.requireNonNull(worldManager);
        this.random = new GameRandom(seed);

        this.auditLog = new MatchAuditLog();
        this.phases = new PhaseController((previous, next, tick) -> audit("phase", previous + "->" + next));
        this.abilityExecutor = new AbilityExecutor(this);
        this.effectResolver = new EffectResolver(this);
        this.actions = new ActionEngine(this, abilityExecutor, effectResolver);
        this.nightResolver = new NightResolver(this, abilityExecutor, effectResolver);
        this.statusService = new StatusService(this);
        this.meeting = new MeetingController(this);
        this.positions = new PositionController(this);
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
    }

    public static GameSession create(
        MinecraftServer server,
        WaitingConfig waitingConfig,
        ArchetypePreset preset,
        List<UUID> playerIds,
        MapDefinition map,
        RoleRoster roster
    ) {
        return create(server, waitingConfig, preset, playerIds, map, roster, 0L);
    }

    public static GameSession create(
        MinecraftServer server,
        WaitingConfig waitingConfig,
        ArchetypePreset preset,
        List<UUID> playerIds,
        MapDefinition map,
        RoleRoster roster,
        long seed
    ) {
        return create(server, waitingConfig, preset, playerIds, map, roster, seed, new HandStateService(),
            new ExistingLevelWorldManager(server));
    }

    public static GameSession create(
        MinecraftServer server,
        WaitingConfig waitingConfig,
        ArchetypePreset preset,
        List<UUID> playerIds,
        MapDefinition map,
        RoleRoster roster,
        long seed,
        HandStateService hands
    ) {
        return create(server, waitingConfig, preset, playerIds, map, roster, seed, hands,
            new ExistingLevelWorldManager(server));
    }

    public static GameSession create(
        MinecraftServer server,
        WaitingConfig waitingConfig,
        ArchetypePreset preset,
        List<UUID> playerIds,
        MapDefinition map,
        RoleRoster roster,
        long seed,
        HandStateService hands,
        WorldManager worldManager
    ) {
        Map<UUID, GamePlayer> players =
            new LinkedHashMap<>();

        for (UUID id : playerIds) {
            players.put(
                id,
                new GamePlayer(
                    id,
                    waitingConfig.gameConfig()
                        .deadYesVoteLimit()
                )
            );
        }

        return new GameSession(
            server,
            waitingConfig.gameConfig(),
            preset,
            map,
            players,
            roster,
            seed,
            hands,
            worldManager
        );
    }

    public GameConfig config() {
        return config;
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
        return phases.phase();
    }

    public long currentTick() {
        return currentTick;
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
        if (phase() == MatchPhase.MEETING) return meeting.remainingTicks(currentTick);
        return phases.remaining(currentTick);
    }

    public int round() { return round; }

    public PositionController positionController() { return positions; }

    public StatusService statuses() { return statusService; }

    public InformationService information() { return information; }

    public MatchHistory history() { return history; }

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

    public boolean phaseDeadlineExpired() { return phases.expired(currentTick); }

    public void audit(String type, String data) { auditLog.record(currentTick, round, phase(), type, data); }

    public List<net.methanium.veiled.debug.AuditEntry> auditEntries() { return auditLog.entries(); }

    public void saveAudit(java.nio.file.Path path) throws java.io.IOException { auditLog.save(path); }

    public ServerPlayer serverPlayer(UUID id) {
        if (server == null) return null;
        return server.getPlayerList().getPlayer(id);
    }

    public PositionAssignment positionFor(UUID id) {
        return positions.assignment(id);
    }

    public String playerName(UUID id) {
        ServerPlayer player = serverPlayer(id);
        return player == null ? id.toString() : player.getName().getString();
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
        this.currentTick = currentTick;

        positions.tick(currentTick);
        if (promptService.tick(currentTick)) synchronizeViews();
        if (promptService.hasPending()) return;

        switch (phase()) {
            case MORNING ->
                tickMorning(currentTick);

            case FREE_DAY ->
                tickFreeDay(currentTick);

            case MEETING ->
                meeting.tick(currentTick);

            case RETURN_HOME ->
                tickReturnHome(currentTick);

            case NIGHT_SELECTION ->
                tickNightSelection(currentTick);

            case NIGHT_RESOLUTION ->
                resolveNight();

            case GAME_END ->
                tickGameEnd(currentTick);
        }
    }

    public MeetingController meeting() {
        return meeting;
    }

    public GamePresentation presentation() { return presentation; }
    public WorldManager worldManager() { return worldManager; }

    public void beginMeetingDiscussion() {
        meeting.beginDiscussion(currentTick());
        synchronizeViews();
    }

    public void onMeetingFinished() {
        finishDay();
    }

    public void beginGameEnd() {
        presentation.revealAllLifeStates();
        phases.begin(MatchPhase.GAME_END, currentTick(), config.gameEndTicks());
        positions.clearLocks();
        synchronizeViews();
    }

    private GameManager serverManager() {
        return ServerRuntime.get(server);
    }

    private void instantiateRoleWithoutSetup(
        GamePlayer player,
        RoleRoster roster
    ) {
        RoleDefinition definition =
            roster.assignments().get(player.id());

        player.setRole(
            new RoleInstance(definition)
        );

        for (String abilityId :
                definition.abilityIds()) {

            player.abilities().add(
                new AbilityInstance(
                    AbilityRegistry.get(abilityId)
                )
            );
        }

    }

    private boolean mayCloseNightEarly(
        long currentTick
    ) {
        if (currentTick <
                nightMinimumEndTick) {
            return false;
        }

        return players().stream()
            .filter(GamePlayer::connected)
            .allMatch(GamePlayer::nightReady);
    }

    private void assignSeatsAndHouses() {
        List<GamePlayer> shuffled = new ArrayList<>(players.values());
        shuffled = new ArrayList<>(random.shuffled(shuffled));
        for (int index = 0; index < shuffled.size(); index++) {
            shuffled.get(index).setSeatIndex(index);
        }
    }

    public void onDeathsFinalized(List<DeathRecord> deaths) {
        boolean publicNow = !concealLifeChanges();
        for (DeathRecord death : deaths) {
            presentation.splash(death.victim(), "splash.veiled.death.title", "splash.veiled.death.subtitle");
            if (publicNow) presentation.revealLifeState(death.victim());
        }
        if (publicNow && !deaths.isEmpty()) synchronizeViews();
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
        synchronizeViews();
    }

    private void deliverMorningInformation() {
        for (Observation observation :
                queuedMorningObservations) {

            information.deliverStored(observation, "night_information");
        }

        queuedMorningObservations.clear();
    }

    public void queueMorningObservation(
        Observation observation
    ) {
        queuedMorningObservations.add(observation);
    }

    public void markReady(UUID playerId) {
        requireParticipant(playerId);
        actions.markReady(playerId);
        synchronizeViews();
    }

    public void nominate(UUID nominator, UUID nominee) {
        requireParticipant(nominator);
        meeting.nominate(nominator, nominee);
    }

    public void selectAbility(UUID actor, UUID abilityInstance, AbilityTarget target) {
        requireParticipant(actor);
        actions.select(actor, abilityInstance, target);
        synchronizeViews();
    }

    public void clearAbilitySelection(UUID actor, UUID abilityInstance) {
        requireParticipant(actor);
        actions.clearSelection(actor, abilityInstance);
        synchronizeViews();
    }

    public void answerPrompt(UUID playerId, UUID promptId, AbilityTarget target) {
        requireParticipant(playerId);
        promptService.answer(playerId, promptId, target);
        synchronizeViews();
    }

    public void skipPrompt(UUID playerId, UUID promptId) {
        requireParticipant(playerId);
        promptService.skip(playerId, promptId);
        synchronizeViews();
    }

    public void start() {
        currentTick = server.getTickCount();
        assignSeatsAndHouses();
        instantiateRoster();
        initializeMinecraftPlayers();
        presentation.beginMatch();
        audit("match_seed", Long.toString(seed));
        audit("role_assignment", roster.assignments().toString());
        resolveEvent(new GameEvent.GameStarted());
        moveMapClock(net.minecraft.world.clock.ClockTimeMarkers.NIGHT);
        presentation.splashAll("splash.veiled.night.title", "splash.veiled.night.subtitle");
        startNight(currentTick);
    }

    private void instantiateRoster() {
        for (GamePlayer player : players.values()) {
            instantiateRoleWithoutSetup(player, roster);
        }
        for (GamePlayer player : players.values()) {
            player.role().definition().setupHook().initialSetup(this, player, player.role());
        }
    }

    private void initializeMinecraftPlayers() {
        for (GamePlayer gamePlayer : players.values()) {
            positions.assign(gamePlayer.id(), new PositionAssignment(PositionKind.HOUSE, slot(gamePlayer).house(), true));
            ServerPlayer player = serverPlayer(gamePlayer.id());
            if (player == null) continue;
            player.setGameMode(GameType.ADVENTURE);
            InventoryPolicy.clear(player);
            teleportToRegion(player, slot(gamePlayer).house());
        }
    }

    public void restoreMatchState(
        ServerPlayer player
    ) {
        GamePlayer gamePlayer =
            findPlayer(player.getUUID());

        if (gamePlayer == null) {
            return;
        }

        player.setGameMode(GameType.ADVENTURE);

        positions.teleportToAssignment(gamePlayer.id());

        presentation.restoreParticipant(player);
        player.setGlowingTag(false);

        if (phase() == MatchPhase.MEETING && meeting.currentNominee() != null
                && meeting.currentNominee().equals(gamePlayer.id())) {
            player.setGlowingTag(true);
        }

        VeiledInventoryPolicy.enforceRestrictedStorage(player);
        synchronizePlayer(gamePlayer.id());
    }

    private void startNight(
        long tick
    ) {
        resetUses(UseResetPolicy.EACH_NIGHT);
        actions.beginNight();

        phases.begin(
            MatchPhase.NIGHT_SELECTION,
            tick,
            config.nightMaximumTicks()
        );

        nightMinimumEndTick =
            tick
            + config.nightMinimumTicks();

        nightMaximumEndTick =
            tick
            + config.nightMaximumTicks();

        synchronizeViews();
    }

    private void tickNightSelection(
        long tick
    ) {
        if (tick >= nightMaximumEndTick) {
            actions.lockAllPlayers();
            closeNight();
            return;
        }

        if (tick < nightMinimumEndTick) {
            return;
        }

        List<GamePlayer> connectedPlayers = players().stream()
            .filter(GamePlayer::connected)
            .toList();
        boolean allReady = !connectedPlayers.isEmpty()
            && connectedPlayers.stream().allMatch(GamePlayer::nightReady);

        if (allReady) {
            closeNight();
        }
    }

    private void closeNight() {
        phases.begin(
            MatchPhase.NIGHT_RESOLUTION,
            currentTick(),
            0
        );
        synchronizeViews();
    }

    private void tickMorning(long tick) {
        if (phases.expired(tick)) {
            phases.begin(MatchPhase.FREE_DAY, tick, config.freeDayTicks());
            for (GamePlayer player : players()) {
                positions.assign(player.id(), new PositionAssignment(PositionKind.FREE, map.daySpawn(), false));
            }
            positions.clearLocks();
            synchronizeViews();
        }
    }

    private void tickFreeDay(long tick) {
        if (positions.allConnectedPlayersInsideTargets(
                players(), player -> slot(player).meetingSeat())) {
            startMeetingPositioning(tick);
            return;
        }
        if (phases.expired(tick)) startMeetingPositioning(tick);
    }

    private void startMeetingPositioning(long tick) {
        if (phase() != MatchPhase.FREE_DAY) {
            throw new IllegalStateException("Meeting positioning can only start during free day");
        }
        long carriedDayTicks = phases.remaining(tick);
        phases.beginOpenEnded(MatchPhase.MEETING, tick);
        resetUses(UseResetPolicy.EACH_MEETING);
        meeting.begin(tick, carriedDayTicks);
        presentation.splashAll("splash.veiled.meeting.title", "splash.veiled.meeting.subtitle");
        synchronizeViews();
    }

    private void startReturnHome() {
        long tick = currentTick();
        moveMapClock(net.minecraft.world.clock.ClockTimeMarkers.NIGHT);
        phases.begin(MatchPhase.RETURN_HOME, tick, config.returnHomeTicks());
        returnHomeArrivalDeadline = tick + config.returnHomeTicks();
        PositionTiming timing = new PositionTiming(config.returnHomeTicks(), config.positionPullTicks());
        for (GamePlayer player : players()) {
            positions.assignAndTransition(
                player.id(),
                new PositionAssignment(PositionKind.HOUSE, slot(player).house(), false),
                tick,
                timing
            );
        }
        presentation.splashAll("splash.veiled.night.title", "splash.veiled.night.subtitle");
        synchronizeViews();
    }

    private void tickReturnHome(long tick) {
        if (positions.allConnectedPlayersInside(players())) {
            positions.lockAllCurrentAssignments();
            startNight(tick);
        } else if (tick >= returnHomeArrivalDeadline + config.positionPullTicks()) {
            positions.forceAllIntoPosition();
            startNight(tick);
        }
    }

    private void resolveNight() {
        if (!nightResolver.started()) nightResolver.begin(actions.lockAllAndSnapshot());
        nightResolver.tick(currentTick);
        if (!nightResolver.complete() || promptService.hasPending()) return;
        if (checkWinConditions()) {
            beginGameEnd();
            return;
        }
        nightResolver.reset();
        advanceRound();
        startMorning();
    }

    void advanceRound() {
        round++;
    }

    private void tickGameEnd(long tick) {
        if (phases.expired(tick)) {
            serverManager().finishSession(this);
        }
    }

    private void startMorning() {
        moveMapClock(net.minecraft.world.clock.ClockTimeMarkers.DAY);
        resetUses(UseResetPolicy.EACH_DAY);
        phases.begin(MatchPhase.MORNING, currentTick(), config.morningTicks());
        presentation.revealAllLifeStates();
        deliverMorningInformation();
        statusService.expire(StatusExpiry.START_OF_MORNING);
        statusService.advanceRound();
        resolveEvent(new GameEvent.MorningStarted(round));
        presentation.splashAll("splash.veiled.day.title", "splash.veiled.day.subtitle", Integer.toString(round));
        if (checkWinConditions()) beginGameEnd();
        synchronizeViews();
    }

    private void finishDay() {
        statusService.expire(StatusExpiry.END_OF_DAY);
        resolveEvent(new GameEvent.EveningStarted(round));
        if (checkWinConditions()) { beginGameEnd(); return; }
        startReturnHome();
    }

    private void moveMapClock(net.minecraft.resources.ResourceKey<net.minecraft.world.clock.ClockTimeMarker> marker) {
        var level = levelFor(map.daySpawn());
        var clock = level.dimensionType().defaultClock().orElseThrow(() ->
            new IllegalStateException("Map world has no default clock: " + map.worldTemplateId()));
        level.clockManager().moveToTimeMarker(clock, marker);
    }

    public void resolveEvent(GameEvent event) {
        resolutionCoordinator.enqueueBatch(List.of(event));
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

    private void resetUses(UseResetPolicy policy) {
        for (GamePlayer player : players()) {
            for (AbilityInstance ability : player.abilities()) {
                if (ability.definition().resetPolicy() == policy) ability.resetUses();
            }
        }
    }

    private void synchronizeViews() {
        for (GamePlayer player : players()) synchronizePlayer(player.id());
    }

    public boolean checkWinConditions() {
        if (outcome != null) return true;
        if (!resolutionCoordinator.stable()) return false;
        var result = winConditions.evaluate();

        if (result.isPresent()) {
            this.outcome = result.get();
            audit("game_outcome", outcome.winningTeam() + ":" + outcome.ruleId());
            return true;
        }

        return false;
    }

    public GameOutcome outcome() {
        return outcome;
    }

    public void onResolutionStable() {
        meeting.removeDeadExecutionBoardOccupants();
        if (phase() == null || phase() == MatchPhase.GAME_END || outcome != null) return;
        if (phase() == MatchPhase.NIGHT_RESOLUTION) return;
        if (checkWinConditions()) beginGameEnd();
    }

    public void notifyRequiredPosition(UUID playerId, PositionAssignment assignment) {
        synchronizePlayer(playerId);
    }

    public void teleportToRegion(ServerPlayer player, PositionRegion region) {
        MinecraftPlayerAdapter.teleport(player, levelFor(region), region);
    }

    public net.minecraft.server.level.ServerLevel levelFor(PositionRegion region) {
        return worldManager.requireLoaded(map.worldTemplateId());
    }

    public void synchronizePlayer(UUID playerId) {
        ServerPlayer player = serverPlayer(playerId);
        GamePlayer gamePlayer = findPlayer(playerId);
        if (player == null || gamePlayer == null || gamePlayer.role() == null) return;
        String json = new Gson().toJson(viewService.build(this, playerId));
        ServerPlayNetworking.send(player, new GameViewPayload(json));
    }

    public void synchronizeViewsPublic() {
        if (server == null) return;
        synchronizeViews();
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

    public void shutdown() {
        try {
            auditLog.save(FabricLoader.getInstance().getConfigDir().resolve("veiled").resolve("logs")
                .resolve(seed + ".jsonl"));
        } catch (java.io.IOException exception) {
            server.sendSystemMessage(Component.literal("Veiled audit log could not be saved: " + exception.getMessage()));
        }
        queuedMorningObservations.clear();
        meeting.clearPendingNomineePresentation();
        presentation.endMatch();
        positions.clear();
        for (GamePlayer gamePlayer : players()) {
            ServerPlayer player = serverPlayer(gamePlayer.id());
            if (player == null) continue;
            InventoryPolicy.clear(player);
            player.setGameMode(GameType.ADVENTURE);
            if (map.waitingSpawn() != null) teleportToRegion(player, map.waitingSpawn());
            ServerPlayNetworking.send(player,
                new net.methanium.veiled.network.payload.SessionEndedPayload());
        }
    }

    public void abort() {
        shutdown();
    }
}
