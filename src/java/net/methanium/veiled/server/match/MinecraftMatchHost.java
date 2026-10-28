package net.methanium.veiled.server.match;

import java.util.UUID;
import java.util.Map;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchHost;
import net.methanium.veiled.game.MatchPresentation;
import net.methanium.veiled.game.MatchViews;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.world.WorldLocation;
import net.methanium.veiled.world.PreparedMatchRuntime;
import net.methanium.veiled.acoustic.AcousticRuntime;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.position.PlayerMovementPort;
import net.methanium.veiled.server.InventoryPolicy;
import net.methanium.veiled.server.MinecraftPlayerAdapter;
import net.methanium.veiled.server.PlayerPersistenceAnchor;
import net.methanium.veiled.server.PlayerSafetyPolicy;
import net.methanium.veiled.server.VeiledInventoryPolicy;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.clock.ClockTimeMarkers;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.level.GameType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.methanium.veiled.voice.VoicePolicyService;

public final class MinecraftMatchHost implements MatchHost {
    private MatchViewPublisher viewPublisher;
    private final MinecraftServer server;
    private final PreparedMatchRuntime runtime;
    private final WorldLocation lobby;
    private final Map<UUID, String> participantNames;
    private final VoicePolicyService voice;
    private final MinecraftMovementPort movement = new MinecraftMovementPort(this);
    private MatchNavigation navigation;
    private MatchCartography cartography;

    @Override
    public void tickNavigation(GameSession session) {
        if (navigation == null) navigation = new MatchNavigation(this, session, runtime.navigation());
        navigation.tick();
        if (cartography == null) cartography = new MatchCartography(this, session);
        cartography.tick();
    }

    public void requestNavigationGraph(UUID player, UUID match, String hash) {
        if (navigation != null) navigation.request(player, match, hash);
    }

    public void requestCartography(UUID player, UUID match, String hash) {
        if (cartography != null) cartography.request(player, match, hash);
    }

    public void resynchronizeCartography(UUID player) {
        if (cartography != null) cartography.forget(player);
    }

    public MinecraftMatchHost(MinecraftServer server, PreparedMatchRuntime runtime, WorldLocation lobby,
            Map<UUID, String> participantNames, VoicePolicyService voice) {
        this.server = server;
        this.runtime = runtime;
        this.lobby = lobby;
        this.participantNames = Map.copyOf(participantNames);
        this.voice = voice;
    }

    public long currentTick() { return server.getTickCount(); }

    private RuntimeMap runtimeMap() { return runtime.world(); }
    public ServerLevel runtimeLevel() { return runtime.world().level(); }
    public AcousticRuntime acoustics() { return runtime.acoustics(); }
    @Override
    public RuntimePositionPlan runtimePositions() { return runtime.positions(); }

    @Override
    public PlayerMovementPort movement() { return movement; }

    public ServerPlayer player(UUID id) {
        return server == null ? null : server.getPlayerList().getPlayer(id);
    }

    public String playerName(UUID id) {
        ServerPlayer player = player(id);
        return player != null ? player.getName().getString() : participantNames.getOrDefault(id, id.toString());
    }

    public ServerLevel levelFor(PositionRegion region) {
        return runtimeMap().level();
    }

    public boolean isMeetingArea(PositionRegion region) {
        return region.equals(runtimeMap().definition().meetingArea());
    }

    public void teleport(ServerPlayer player, PositionRegion region) {
        MinecraftPlayerAdapter.teleport(player, levelFor(region), region);
    }

    private record MapClock(ServerLevel level, net.minecraft.core.Holder<WorldClock> clock) {}

    private MapClock mapClock() {
        ServerLevel level = runtimeMap().level();
        var clock = level.dimensionType().defaultClock().orElseThrow(() ->
            new IllegalStateException("Map world has no default clock: " + runtimeMap().runtimeId()));
        return new MapClock(level, clock);
    }

    @Override
    public void beginEvening() {
        MapClock mapClock = mapClock();
        var manager = mapClock.level().clockManager();
        manager.setPaused(mapClock.clock(), false);
        manager.moveToTimeMarker(mapClock.clock(), ClockTimeMarkers.NIGHT);
    }

    @Override
    public void pauseWorldTime() {
        MapClock mapClock = mapClock();
        mapClock.level().clockManager().setPaused(mapClock.clock(), true);
    }

    @Override
    public void resumeWorldTime() {
        MapClock mapClock = mapClock();
        mapClock.level().clockManager().setPaused(mapClock.clock(), false);
    }

    @Override
    public void freezeAtMidnight() {
        MapClock mapClock = mapClock();
        var manager = mapClock.level().clockManager();
        long current = manager.getInstance(mapClock.clock()).totalTicks();
        long dayBase = Math.floorDiv(current, 24_000L) * 24_000L;
        long midnight = dayBase + 18_000L;
        if (current > midnight) midnight += 24_000L;
        manager.setTotalTicks(mapClock.clock(), midnight);
        manager.setPaused(mapClock.clock(), true);
    }

    @Override
    public void beginMorning() {
        MapClock mapClock = mapClock();
        var manager = mapClock.level().clockManager();
        manager.setPaused(mapClock.clock(), false);
        manager.moveToTimeMarker(mapClock.clock(), ClockTimeMarkers.DAY);
    }

    @Override
    public MatchPresentation presentation(GameSession session) {
        return new MinecraftPresentation(session, server, this, voice);
    }

    @Override
    public MatchViews views(GameSession session) {
        if (viewPublisher == null) viewPublisher = new MatchViewPublisher(session, this);
        return viewPublisher;
    }

    public MatchViewPublisher viewPublisher() { return viewPublisher; }

    public void initializeParticipant(UUID id, PositionRegion house) {
        ServerPlayer player = player(id);
        if (player == null) return;
        PlayerSafetyPolicy.enforce(player);
        player.setGameMode(GameType.ADVENTURE);
        if (player.level() != lobby.level()) MinecraftPlayerAdapter.teleport(player, lobby.level(), lobby.position());
        InventoryPolicy.clear(player);
        grantSpyglass(player);
        try (var scope = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.PARTICIPANT_TELEPORT)) {
            teleport(player, house);
        }
    }

    /** The inventory is reset when a match starts and when a participant reconnects. */
    private static void grantSpyglass(ServerPlayer player) {
        var inventory = player.getInventory();
        inventory.setItem(0, new ItemStack(Items.SPYGLASS));
        inventory.setChanged();
    }

    public void prepareReconnectedParticipant(UUID id) {
        resynchronizeCartography(id);
        if (navigation != null) navigation.forget(id);
        ServerPlayer player = player(id);
        if (player == null) return;
        PlayerSafetyPolicy.enforce(player);
        player.setGameMode(GameType.ADVENTURE);
        grantSpyglass(player);
    }

    public void enforceRestrictedInventory(UUID id) {
        ServerPlayer player = player(id);
        if (player != null) VeiledInventoryPolicy.enforceRestrictedStorage(player);
    }

    public void releaseParticipant(UUID id) {
        if (navigation != null) navigation.forget(id);
        ServerPlayer player = player(id);
        if (player == null) return;
        PlayerSafetyPolicy.enforce(player);
        InventoryPolicy.clear(player);
        player.setGameMode(GameType.ADVENTURE);
        PlayerPersistenceAnchor.evacuate(player, lobby);
        PlayerSafetyPolicy.release(player);
        if (player.connection != null) {
            ((net.methanium.veiled.mixin.PlayerListDataAccess) server.getPlayerList())
                .veiled$playerDataStorage().save(player);
        }
    }

    @Override
    public String runtimeWorldId() { return runtimeMap().level().dimension().identifier().toString(); }
}
