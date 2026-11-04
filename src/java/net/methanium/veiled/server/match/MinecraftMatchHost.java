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
import net.methanium.veiled.server.item.ItemStackAdapter;
import net.methanium.veiled.game.item.ItemLocation;
import net.methanium.veiled.game.item.MatchItem;
import net.methanium.veiled.item.VeiledItems;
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
    private final ItemStackAdapter itemStacks = new ItemStackAdapter();
    private final net.methanium.veiled.server.item.MatchItemCoordinator itemCoordinator =
        new net.methanium.veiled.server.item.MatchItemCoordinator(this);
    private final net.methanium.veiled.server.item.LanternLightManager lanternLights =
        new net.methanium.veiled.server.item.LanternLightManager();

    @Override
    public void tickNavigation(GameSession session) {
        if (navigation == null) navigation = new MatchNavigation(this, session, runtime.navigation());
        navigation.tick();
        if (cartography == null) cartography = new MatchCartography(this, session);
        cartography.tick();
        lanternLights.tick(session, runtimeLevel(), this::player);
        retryItemDeliveries(session);
    }

    @Override
    public void deliverMatchItems(GameSession session, java.util.List<MatchItem> items) {
        for (MatchItem item : items) deliverMatchItem(session, item);
    }

    @Override public void restoreMatchInventory(GameSession session, UUID playerId) {
        itemCoordinator.restorePlayerInventory(session, playerId);
    }

    @Override public void reconcileMatchInventory(GameSession session, UUID playerId) {
        itemCoordinator.reconcilePlayer(session, playerId);
    }

    private void retryItemDeliveries(GameSession session) {
        for (UUID itemId : session.items().pendingDeliveries()) deliverMatchItem(session, session.items().require(itemId));
    }

    private void deliverMatchItem(GameSession session, MatchItem item) {
        if (!(item.location() instanceof ItemLocation.Delivery delivery)) return;
        ServerPlayer recipient = player(delivery.recipientId());
        if (recipient != null) {
            int representedSlot = findItemSlot(recipient, item.id());
            if (representedSlot >= 0) {
                MatchItem moved = session.items().moveFromSystem(item.id(),
                    new ItemLocation.Held(recipient.getUUID(), representedSlot),
                    server.getTickCount());
                recipient.getInventory().setItem(representedSlot, itemStacks.create(moved));
                recipient.getInventory().setChanged();
                session.itemSystems().fulfillment().markItemMaterialized(item.id());
                return;
            }
        }
        int inventorySlot = recipient == null ? -1 : findDeliverySlot(recipient, delivery);
        if (inventorySlot >= 0) {
            MatchItem moved = session.items().moveFromSystem(item.id(),
                new ItemLocation.Held(recipient.getUUID(), inventorySlot), server.getTickCount());
            recipient.getInventory().setItem(inventorySlot, itemStacks.create(moved));
            recipient.getInventory().setChanged();
            session.itemSystems().fulfillment().markItemMaterialized(item.id());
            return;
        }
        if (delivery.target() instanceof net.methanium.veiled.game.item.DeliveryTarget.AtPlayer) {
            if (recipient != null) dropAtPlayer(session, recipient, item);
            return;
        }
        var gamePlayer = session.findPlayer(delivery.recipientId());
        if (gamePlayer == null) return;
        var house = session.slot(gamePlayer).house();
        var safe = findSafeHouseFloor(house);
        if (safe == null) return;
        UUID entityId = UUID.randomUUID();
        MatchItem moved = session.items().moveFromSystem(item.id(), new ItemLocation.Ground(entityId), server.getTickCount());
        var stack = itemStacks.create(moved);
        var entity = new net.minecraft.world.entity.item.ItemEntity(runtimeLevel(),
            safe.getX() + 0.5, safe.getY(), safe.getZ() + 0.5, stack);
        entity.setUUID(entityId);
        entity.setUnlimitedLifetime();
        entity.setPickUpDelay(0);
        if (!runtimeLevel().addFreshEntity(entity)) {
            MatchItem current = session.items().require(item.id());
            session.items().moveFromSystem(current.id(), new ItemLocation.Delivery(delivery.recipientId(), delivery.target()),
                server.getTickCount());
            return;
        }
        session.itemSystems().fulfillment().markItemMaterialized(item.id());
    }

    private int findItemSlot(ServerPlayer player, UUID itemId) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (!net.methanium.veiled.server.VeiledInventoryPolicy.allowedSlot(slot)) continue;
            var representedId = inventory.getItem(slot).get(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE);
            if (itemId.toString().equals(representedId)) return slot;
        }
        return -1;
    }

    private int findDeliverySlot(ServerPlayer player, ItemLocation.Delivery delivery) {
        if (delivery.target() instanceof net.methanium.veiled.game.item.DeliveryTarget.ReservedSlot reserved) {
            var inventory = player.getInventory();
            return inventory.getItem(reserved.slot()).isEmpty() ? reserved.slot() : -1;
        }
        return findHotbarOrOffhandSlot(player);
    }

    private void dropAtPlayer(GameSession session, ServerPlayer player, MatchItem item) {
        UUID entityId = UUID.randomUUID();
        MatchItem moved = session.items().moveFromSystem(item.id(), new ItemLocation.Ground(entityId), server.getTickCount());
        var entity = new net.minecraft.world.entity.item.ItemEntity(runtimeLevel(), player.getX(), player.getY(),
            player.getZ(), itemStacks.create(moved));
        entity.setUUID(entityId);
        entity.setUnlimitedLifetime();
        entity.setPickUpDelay(0);
        if (runtimeLevel().addFreshEntity(entity)) {
            session.itemSystems().fulfillment().markItemMaterialized(item.id());
        } else {
            MatchItem current = session.items().require(item.id());
            session.items().moveFromSystem(current.id(), item.location(), server.getTickCount());
        }
    }

    private int insertHotbarOrOffhand(ServerPlayer player, ItemStack stack) {
        var inventory = player.getInventory();
        int slot = findHotbarOrOffhandSlot(player);
        if (slot >= 0) {
            inventory.setItem(slot, stack);
            inventory.setChanged();
        }
        return slot;
    }

    private int findHotbarOrOffhandSlot(ServerPlayer player) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < 9; slot++) {
            if (!inventory.getItem(slot).isEmpty()) continue;
            return slot;
        }
        int offhand = net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND;
        if (inventory.getItem(offhand).isEmpty()) {
            return offhand;
        }
        return -1;
    }

    private net.minecraft.core.BlockPos findSafeHouseFloor(PositionRegion house) {
        var anchor = house.anchor();
        int centerX = net.minecraft.util.Mth.floor(anchor.x());
        int centerY = net.minecraft.util.Mth.floor(anchor.y());
        int centerZ = net.minecraft.util.Mth.floor(anchor.z());
        for (int radius = 0; radius <= Math.min(6, Math.ceil(house.radius())); radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius
                            || !house.horizontalRegion().contains(centerX + dx + 0.5, centerZ + dz + 0.5)) continue;
                    for (int dy = 0; dy >= -3; dy--) {
                        var floor = new net.minecraft.core.BlockPos(centerX + dx, centerY + dy, centerZ + dz);
                        var above = floor.above();
                        var second = above.above();
                        if (runtimeLevel().getBlockState(floor).isFaceSturdy(runtimeLevel(), floor,
                                    net.minecraft.core.Direction.UP)
                                && runtimeLevel().getBlockState(above).getCollisionShape(runtimeLevel(), above).isEmpty()
                                && runtimeLevel().getBlockState(second).getCollisionShape(runtimeLevel(), second).isEmpty()) {
                            return above;
                        }
                    }
                }
            }
        }
        return null;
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
        PlayerSafetyPolicy.initializeNewMatch(player);
        player.setGameMode(GameType.ADVENTURE);
        if (player.level() != lobby.level()) MinecraftPlayerAdapter.teleport(player, lobby.level(), lobby.position());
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
    }

    public void enforceRestrictedInventory(UUID id) {
        ServerPlayer player = player(id);
        if (player != null) VeiledInventoryPolicy.enforceRestrictedStorage(player);
    }

    public void releaseParticipant(UUID id) {
        lanternLights.removePlayer(id, runtimeLevel());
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

    @Override public net.methanium.veiled.game.photography.PhotographRepository photographRepository(UUID matchId) {
        var directory = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
            .resolve("veiled/runtime").resolve(matchId.toString()).resolve("photographs");
        return new net.methanium.veiled.server.photography.PhotographStore(directory);
    }
}
