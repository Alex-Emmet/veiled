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
    @Override public net.methanium.veiled.journal.MatchJournal createJournal(GameSession session) {
        return net.methanium.veiled.journal.MatchJournal.open(session);
    }
    private MatchViewPublisher viewPublisher;
    private final ShopViewPublisher shopViews = new ShopViewPublisher();
    public ShopViewPublisher shopViews() { return shopViews; }
    private final MinecraftServer server;
    private final PreparedMatchRuntime runtime;
    private final java.util.function.Consumer<ServerPlayer> lobbyEntry;
    private final Map<UUID, String> participantNames;
    private final VoicePolicyService voice;
    private final MinecraftMovementPort movement;
    private MatchNavigation navigation;
    private MatchCartography cartography;
    private final HouseOccupancyTracker houseOccupancy = new HouseOccupancyTracker();
    private final ItemStackAdapter itemStacks = new ItemStackAdapter();
    private final net.methanium.veiled.server.item.GroundItemMaterializer groundItems =
        new net.methanium.veiled.server.item.GroundItemMaterializer();
    private final net.methanium.veiled.server.item.MatchItemCoordinator itemCoordinator =
        new net.methanium.veiled.server.item.MatchItemCoordinator(this);
    private final net.methanium.veiled.server.item.LanternLightManager lanternLights =
        new net.methanium.veiled.server.item.LanternLightManager();
    private final Map<UUID, Long> nextDeliveryAttempt = new java.util.HashMap<>();
    private long nextPreparationAttempt;

    @Override
    public void tickNavigation(GameSession session) {
        houseOccupancy.tick(session, this);
        if (navigation == null) navigation = new MatchNavigation(this, session, runtime.navigation());
        navigation.tick();
        if (cartography == null) cartography = new MatchCartography(this, session);
        cartography.tick();
        lanternLights.tick(session, runtimeLevel(), this::player);
        publishShopEvents(session);
        retryShopPreparation(session);
        retryItemDeliveries(session);
        shopViews.tick(session, server);
    }

    @Override
    public void deliverMatchItems(GameSession session, java.util.List<MatchItem> items) {
        for (MatchItem item : items) deliverMatchItem(session, item);
    }

    @Override public void publishShopEvents(GameSession session) {
        var delivered = new java.util.ArrayList<net.methanium.veiled.game.economy.ShopOrderEvent>();
        for (var event : session.shop().events()) {
            ServerPlayer recipient = player(event.buyer());
            if (recipient == null) continue;
            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(recipient,
                new net.methanium.veiled.network.payload.gameplay.ShopNotificationPayload(
                    session.matchId().value(), event.definitionId(),
                    event.status().name().toLowerCase(java.util.Locale.ROOT), event.amount()));
            delivered.add(event);
        }
        session.shop().acknowledgeEvents(delivered);
    }

    @Override public void restoreMatchInventory(GameSession session, UUID playerId) {
        itemCoordinator.restorePlayerInventory(session, playerId);
    }

    @Override public void reconcileMatchInventory(GameSession session, UUID playerId) {
        itemCoordinator.reconcilePlayer(session, playerId);
    }

    @Override public java.util.Set<UUID> synchronizeTransformedItems(GameSession session,
            java.util.Set<UUID> itemIds) {
        var synchronizedItems = new java.util.HashSet<UUID>();
        for (UUID itemId : itemIds) {
            if (itemCoordinator.refreshTransformedItem(session, session.items().require(itemId))) {
                synchronizedItems.add(itemId);
            }
        }
        return java.util.Set.copyOf(synchronizedItems);
    }

    @Override public java.util.Set<UUID> deliverExposureCompletions(GameSession session,
            java.util.Map<UUID, net.methanium.veiled.game.photography.PhotographyService.ExposureCompletion> completions) {
        var delivered = new java.util.HashSet<UUID>();
        completions.forEach((exposureId, completion) -> {
            ServerPlayer recipient = player(completion.playerId());
            if (recipient == null) return;
            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(recipient,
                new net.methanium.veiled.network.payload.photography.PhotographResultPayload(
                    session.matchId().value(), exposureId,
                    net.methanium.veiled.network.payload.photography.PhotographOutcome.SAVED,
                    "message.veiled.photograph.saved"));
            delivered.add(exposureId);
        });
        return java.util.Set.copyOf(delivered);
    }

    private void retryItemDeliveries(GameSession session) {
        if (session.paused()) return;
        long now = server.getTickCount();
        var pending = session.items().pendingDeliveries();
        nextDeliveryAttempt.keySet().removeIf(itemId -> !pending.contains(itemId));
        for (UUID itemId : pending) {
            if (now < nextDeliveryAttempt.getOrDefault(itemId, 0L)) continue;
            deliverMatchItem(session, session.items().require(itemId));
            if (session.items().require(itemId).location() instanceof ItemLocation.Delivery) {
                nextDeliveryAttempt.put(itemId, now + 20);
            } else {
                nextDeliveryAttempt.remove(itemId);
            }
        }
    }

    private void retryShopPreparation(GameSession session) {
        if (session.paused()) return;
        long now = server.getTickCount();
        if (now < nextPreparationAttempt) return;
        nextPreparationAttempt = now + 20;
        try {
            session.host().deliverMatchItems(session, session.itemSystems().retryShopPreparation(session.currentTick()));
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error("Shop order preparation retry failed for match {}",
                session.matchId().value(), failure);
        }
    }

    private void deliverMatchItem(GameSession session, MatchItem item) {
        if (session.paused()) return;
        if (!(item.location() instanceof ItemLocation.Delivery delivery)) return;
        ServerPlayer recipient = player(delivery.recipientId());
        if (recipient != null) {
            int representedSlot = findItemSlot(recipient, item.id());
            if (representedSlot >= 0) {
                MatchItem moved = session.items().moveFromSystem(item.id(),
                    new ItemLocation.Held(recipient.getUUID(), representedSlot),
                    session.currentTick());
                recipient.getInventory().setItem(representedSlot, itemStacks.create(moved));
                recipient.getInventory().setChanged();
                session.itemSystems().onItemMaterialized(item.id());
                publishShopEvents(session);
                return;
            }
        }
        int inventorySlot = recipient == null ? -1 : findDeliverySlot(recipient, delivery);
        if (inventorySlot >= 0) {
            MatchItem moved = session.items().moveFromSystem(item.id(),
                new ItemLocation.Held(recipient.getUUID(), inventorySlot), session.currentTick());
            recipient.getInventory().setItem(inventorySlot, itemStacks.create(moved));
            recipient.getInventory().setChanged();
            session.itemSystems().onItemMaterialized(item.id());
            publishShopEvents(session);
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
        UUID entityId = deliveryEntityId(item.id());
        var level = runtimeLevel();
        var entity = level.getEntity(entityId);
        if (!(entity instanceof net.minecraft.world.entity.item.ItemEntity)) {
            entity = groundItems.create(level, entityId,
                new net.minecraft.world.phys.Vec3(safe.getX() + 0.5, safe.getY(), safe.getZ() + 0.5), itemStacks.create(item));
            if (!groundItems.spawn(level, (net.minecraft.world.entity.item.ItemEntity) entity)) return;
        }
        MatchItem moved = session.items().moveFromSystem(item.id(), new ItemLocation.Ground(entityId), session.currentTick());
        ((net.minecraft.world.entity.item.ItemEntity) entity).setItem(itemStacks.create(moved));
        session.itemSystems().onItemMaterialized(item.id());
        publishShopEvents(session);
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
        UUID entityId = deliveryEntityId(item.id());
        var level = runtimeLevel();
        var entity = level.getEntity(entityId);
        if (!(entity instanceof net.minecraft.world.entity.item.ItemEntity)) {
            entity = groundItems.create(level, entityId,
                new net.minecraft.world.phys.Vec3(player.getX(), player.getY(), player.getZ()), itemStacks.create(item));
            if (!groundItems.spawn(level, (net.minecraft.world.entity.item.ItemEntity) entity)) return;
        }
        MatchItem moved = session.items().moveFromSystem(item.id(), new ItemLocation.Ground(entityId), session.currentTick());
        ((net.minecraft.world.entity.item.ItemEntity) entity).setItem(itemStacks.create(moved));
        session.itemSystems().onItemMaterialized(item.id());
        publishShopEvents(session);
    }

    private static UUID deliveryEntityId(UUID itemId) {
        return UUID.nameUUIDFromBytes(("veiled:delivery:" + itemId)
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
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

    public void requestNavigationGraph(ServerPlayer player, UUID context, long sequence, String hash) {
        if (navigation != null) navigation.request(player, context, sequence, hash);
    }

    public void requestCartography(ServerPlayer player, UUID context, long sequence, String hash) {
        if (cartography != null) cartography.request(player, context, sequence, hash);
    }

    public void resynchronizeCartography(UUID player) {
        if (cartography != null) cartography.forget(player);
    }

    public MinecraftMatchHost(MinecraftServer server, PreparedMatchRuntime runtime, WorldLocation lobby,
            Map<UUID, String> participantNames, VoicePolicyService voice) {
        this(server, runtime, player -> PlayerPersistenceAnchor.evacuate(player, lobby), participantNames, voice);
    }
    public MinecraftMatchHost(MinecraftServer server, PreparedMatchRuntime runtime, java.util.function.Consumer<ServerPlayer> lobbyEntry,
            Map<UUID, String> participantNames, VoicePolicyService voice) {
        this.server = server;
        this.runtime = runtime;
        movement = new MinecraftMovementPort(this, correction -> MovementCorrectionWindows.record(runtime.acoustics().contextId().value(), correction));
        this.lobbyEntry = lobbyEntry;
        this.participantNames = Map.copyOf(participantNames);
        this.voice = voice;
    }

    @Override public net.methanium.veiled.game.resolution.ResolutionObserver resolutionObserver(UUID matchId) {
        return new net.methanium.veiled.game.resolution.ResolutionObserver() {
            @Override public void observed(Observation observation) {
                var metrics = net.methanium.veiled.debug.performance.PerformanceRegistry.shared;
                metrics.record(net.methanium.veiled.debug.performance.PerformanceStage.RULE_RESOLUTION, observation.executionNanos());
                metrics.add(net.methanium.veiled.debug.performance.PerformanceCounter.RULE_CANDIDATES_PROCESSED, observation.candidatesProcessed());
                switch (observation.status()) {
                    case DEFERRED -> metrics.add(net.methanium.veiled.debug.performance.PerformanceCounter.RULE_PUMP_DEFERRED, 1);
                    case WAITING_FOR_PROMPT -> metrics.add(net.methanium.veiled.debug.performance.PerformanceCounter.RULE_PUMP_PROMPT_WAIT, 1);
                    case FAILED -> metrics.add(net.methanium.veiled.debug.performance.PerformanceCounter.RULE_PUMP_FAILED, 1);
                    default -> { }
                }
            }
            @Override public void failed(String reason, Throwable cause) {
                if (cause != null) net.methanium.veiled.server.ServerRuntime.recordFailure(server,
                    net.methanium.veiled.debug.performance.PerformanceStage.RULE_RESOLUTION, cause, matchId);
            }
        };
    }

    public long currentTick() { return server.getTickCount(); }

    private RuntimeMap runtimeMap() { return runtime.world(); }
    public net.methanium.veiled.map.MapDefinition runtimeDefinition() { return runtime.world().definition(); }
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
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).transitioning(player);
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
        lobbyEntry.accept(player);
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
        return new net.methanium.veiled.server.photography.PhotoStorageLease(
            new net.methanium.veiled.server.photography.PhotographStore(directory));
    }
}
