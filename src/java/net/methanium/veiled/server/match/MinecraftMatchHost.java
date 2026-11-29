package net.methanium.veiled.server.match;

import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.server.item.inventory.*;
import net.methanium.veiled.server.item.physical.*;

import net.methanium.veiled.presentation.journal.storage.*;

import net.methanium.veiled.game.session.contract.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.item.*;
import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.game.knowledge.information.delivery.Observation;
import net.methanium.veiled.game.knowledge.information.domain.InformationCandidateStore;

import java.util.UUID;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.contract.MatchHost;
import net.methanium.veiled.game.session.contract.MatchPresentation;
import net.methanium.veiled.game.session.contract.MatchViews;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.position.PlayerMovementPort;
import net.methanium.veiled.server.runtime.InventoryPolicy;
import net.methanium.veiled.server.connection.MinecraftPlayerAdapter;
import net.methanium.veiled.server.connection.PlayerPersistenceAnchor;
import net.methanium.veiled.server.connection.PlayerPersistenceCoordinator.PlayerSaveReceipt;
import net.methanium.veiled.server.connection.PlayerPersistenceCoordinator.SavePurpose;
import net.methanium.veiled.server.connection.PlayerSafetyPolicy;
import net.methanium.veiled.server.item.inventory.VeiledInventoryPolicy;
import net.methanium.veiled.server.item.ItemStackAdapter;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.item.VeiledItems;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.clock.ClockTimeMarkers;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.level.GameType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.methanium.veiled.infrastructure.voice.VoicePolicyService;

public final class MinecraftMatchHost implements MatchHost {
    private final InformationCandidateStore informationCandidates;

    @Override public InformationCandidateStore informationCandidateStore() {
        return informationCandidates;
    }

    @Override public net.methanium.veiled.presentation.journal.storage.MatchJournal createJournal(GameSession session) {
        return net.methanium.veiled.presentation.journal.storage.MatchJournal.open(session);
    }
    @Override public void openJournal(GameSession session, net.methanium.veiled.game.history.output.MatchHistoryOutput output) {
        var journal = (net.methanium.veiled.presentation.journal.storage.MatchJournal) output;
        journal.startOpening();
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
    private final net.methanium.veiled.server.item.physical.GroundItemMaterializer groundItems =
        new net.methanium.veiled.server.item.physical.GroundItemMaterializer();
    private final net.methanium.veiled.server.item.physical.MatchItemCoordinator itemCoordinator =
        new net.methanium.veiled.server.item.physical.MatchItemCoordinator(this);
    private final net.methanium.veiled.server.item.physical.LanternLightManager lanternLights =
        new net.methanium.veiled.server.item.physical.LanternLightManager();
    private final Map<PositionRegion, java.util.List<net.minecraft.core.BlockPos>> deliveryFloors = new java.util.HashMap<>();
    private final Map<UUID, PlayerSaveReceipt> participantCheckpoints = new java.util.HashMap<>();
    private long nextPreparationAttempt;

    @Override
    public void tickNavigation(GameSession session) {
        houseOccupancy.tick(session, this);
        if (navigation == null) navigation = new MatchNavigation(this, session, runtime.navigation());
        navigation.tick();
        if (cartography == null) cartography = new MatchCartography(this, session);
        cartography.tick();
        lanternLights.tick(session, runtimeLevel(), this::player);
        if (viewPublisher != null) viewPublisher.publishLanternProxies(lanternLights);
        retryShopPreparation(session);
        retryMaterializationAcknowledgements(session);
        retryItemDeliveries(session);
        drainShopEvents(session);
        shopViews.tick(session, server);
    }

    @Override public void publishShopEvents(GameSession session) {}

    private void drainShopEvents(GameSession session) {
        if (session.paused() || session.itemSystems().closing()) return;
        session.shop().publishEvents(session.itemSystems().allowanceForTick(session.currentTick()), event -> {
            ServerPlayer recipient = player(event.buyer());
            if (recipient == null) return false;
            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(recipient,
                new net.methanium.veiled.network.payload.gameplay.shop.ShopNotificationPayload(
                    session.matchId().value(), event.definitionId(),
                    event.status().name().toLowerCase(java.util.Locale.ROOT), event.amount()));
            return true;
        });
    }

    @Override public void restoreMatchInventory(GameSession session, UUID playerId) {
        itemCoordinator.restorePlayerInventory(session, playerId);
    }

    @Override public void reconcileMatchInventory(GameSession session, UUID playerId) {
        itemCoordinator.reconcilePlayer(session, playerId);
    }

    @Override public java.util.Set<UUID> synchronizeTransformedItems(GameSession session,
            java.util.Set<UUID> itemIds) {
        return itemCoordinator.refreshTransformedItems(session, itemIds);
    }

    @Override public java.util.Set<UUID> deliverExposureCompletions(GameSession session,
            java.util.Map<UUID, net.methanium.veiled.game.items.photography.PhotographyService.ExposureCompletion> completions) {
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
        if (session.paused() || session.itemSystems().closing() || session.itemSystems().preparingMorning()) return;
        long now = session.currentTick();
        var budget = session.itemSystems().allowanceForTick(now);
        for (int attempt = 0; attempt < 8 && budget.trySpend(); attempt++) {
            var item = session.items().pollDelivery(now);
            if (item == null) return;
            try {
                deliverMatchItem(session, item);
            } finally {
                session.items().retryDelivery(item, net.methanium.veiled.game.session.random.TickMath.deadline(now, 20));
            }
        }
    }

    private void retryMaterializationAcknowledgements(GameSession session) {
        if (session.paused() || session.itemSystems().closing()) return;
        var budget = session.itemSystems().allowanceForTick(session.currentTick());
        var visited = new java.util.HashSet<UUID>();
        for (int attempt = 0; attempt < 4 && budget.trySpend(); attempt++) {
            UUID itemId = session.itemSystems().fulfillment().pollMaterialization();
            if (itemId == null || !visited.add(itemId)) return;
            MatchItem current = session.items().require(itemId);
            if (!current.matchId().equals(session.matchId().value())) continue;
            net.minecraft.world.item.ItemStack represented = null;
            if (current.location() instanceof ItemLocation.Held held) {
                ServerPlayer recipient = player(held.playerId());
                if (recipient != null) represented = recipient.getInventory().getItem(held.slot());
            } else if (current.location() instanceof ItemLocation.Ground ground) {
                var entity = runtimeLevel().getEntity(ground.entityId());
                if (entity instanceof net.minecraft.world.entity.item.ItemEntity dropped) represented = dropped.getItem();
            }
            if (represented != null
                    && current.id().toString().equals(represented.get(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE))
                    && java.util.Objects.equals(current.revision(), represented.get(net.methanium.veiled.item.VeiledItems.ITEM_REVISION))) {
                session.itemSystems().onItemMaterialized(current);
            }
        }
    }

    private void retryShopPreparation(GameSession session) {
        if (session.paused() || session.itemSystems().closing()) return;
        long now = server.getTickCount();
        if (now < nextPreparationAttempt) return;
        nextPreparationAttempt = now + 20;
        try {
            session.itemSystems().retryShopPreparation(session.currentTick());
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error("Shop order preparation retry failed for match {}",
                session.matchId().value(), failure);
        }
    }

    private void deliverMatchItem(GameSession session, MatchItem item) {
        if (session.paused() || session.itemSystems().closing()) return;
        if (!session.items().require(item.id()).equals(item)) return;
        if (!(item.location() instanceof ItemLocation.Delivery delivery)) return;
        ServerPlayer recipient = player(delivery.recipientId());
        if (recipient != null) {
            int representedSlot = findItemSlot(recipient, item.id());
            if (representedSlot >= 0) {
                deliverToSlot(session, item, recipient, representedSlot);
                return;
            }
        }
        int inventorySlot = recipient == null ? -1 : findDeliverySlot(recipient, delivery);
        if (inventorySlot >= 0) {
            deliverToSlot(session, item, recipient, inventorySlot);
            return;
        }
        if (delivery.target() instanceof net.methanium.veiled.game.items.item.model.DeliveryTarget.AtPlayer) {
            if (recipient != null) dropAt(session, item,
                new net.minecraft.world.phys.Vec3(recipient.getX(), recipient.getY(), recipient.getZ()));
            return;
        }
        var gamePlayer = session.findPlayer(delivery.recipientId());
        if (gamePlayer == null) return;
        var house = session.slot(gamePlayer).house();
        var safe = findSafeHouseFloor(house);
        if (safe == null) return;
        dropAt(session, item, new net.minecraft.world.phys.Vec3(safe.getX() + 0.5, safe.getY(), safe.getZ() + 0.5));
    }

    private void deliverToSlot(GameSession session, MatchItem item, ServerPlayer recipient, int slot) {
        session.itemSystems().retainMaterialization(item);
        MatchItem moved = session.items().moveFromSystem(item.id(),
            new ItemLocation.Held(recipient.getUUID(), slot), session.currentTick());
        recipient.getInventory().setItem(slot, itemStacks.create(moved));
        recipient.getInventory().setChanged();
        session.itemSystems().onItemMaterialized(moved);
    }

    private int findItemSlot(ServerPlayer player, UUID itemId) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (!net.methanium.veiled.server.item.inventory.VeiledInventoryPolicy.allowedSlot(slot)) continue;
            var representedId = inventory.getItem(slot).get(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE);
            if (itemId.toString().equals(representedId)) return slot;
        }
        return -1;
    }

    private int findDeliverySlot(ServerPlayer player, ItemLocation.Delivery delivery) {
        if (delivery.target() instanceof net.methanium.veiled.game.items.item.model.DeliveryTarget.ReservedSlot reserved) {
            var inventory = player.getInventory();
            return inventory.getItem(reserved.slot()).isEmpty() ? reserved.slot() : -1;
        }
        return findHotbarOrOffhandSlot(player);
    }

    private void dropAt(GameSession session, MatchItem item, net.minecraft.world.phys.Vec3 position) {
        session.itemSystems().retainMaterialization(item);
        UUID entityId = deliveryEntityId(item.id());
        var level = runtimeLevel();
        var entity = level.getEntity(entityId);
        if (!(entity instanceof net.minecraft.world.entity.item.ItemEntity)) {
            entity = groundItems.create(level, entityId, position, itemStacks.create(item));
            if (!groundItems.spawn(level, (net.minecraft.world.entity.item.ItemEntity) entity)) return;
        }
        MatchItem moved = session.items().moveFromSystem(item.id(), new ItemLocation.Ground(entityId), session.currentTick());
        ((net.minecraft.world.entity.item.ItemEntity) entity).setItem(itemStacks.create(moved));
        session.itemSystems().onItemMaterialized(moved);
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
        var level = runtimeLevel();
        for (var floor : deliveryFloors.computeIfAbsent(house, MinecraftMatchHost::deliveryFloorCandidates)) {
            if (!level.hasChunk(floor.getX() >> 4, floor.getZ() >> 4)) continue;
            var above = floor.above();
            var second = above.above();
            if (level.getBlockState(floor).isFaceSturdy(level, floor, net.minecraft.core.Direction.UP)
                    && level.getBlockState(above).getCollisionShape(level, above).isEmpty()
                    && level.getBlockState(second).getCollisionShape(level, second).isEmpty()) {
                return above;
            }
        }
        return null;
    }

    private static java.util.List<net.minecraft.core.BlockPos> deliveryFloorCandidates(PositionRegion house) {
        var anchor = house.anchor();
        int centerX = net.minecraft.util.Mth.floor(anchor.x());
        int centerY = net.minecraft.util.Mth.floor(anchor.y());
        int centerZ = net.minecraft.util.Mth.floor(anchor.z());
        var region = house.horizontalRegion();
        var candidates = new java.util.ArrayList<net.minecraft.core.BlockPos>();
        for (int radius = 0; radius <= Math.min(6, Math.ceil(house.radius())); radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius
                            || !region.contains(centerX + dx + 0.5, centerZ + dz + 0.5)) continue;
                    for (int dy = 0; dy >= -3; dy--) {
                        candidates.add(new net.minecraft.core.BlockPos(centerX + dx, centerY + dy, centerZ + dz));
                    }
                }
            }
        }
        return java.util.List.copyOf(candidates);
    }

    public void requestNavigationGraph(ServerPlayer player, UUID context, long sequence, String hash, NavigationTransferAddress page) {
        if (navigation != null) navigation.request(player, context, sequence, hash, page);
    }

    public void requestCartography(ServerPlayer player, net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Request request) {
        if (cartography != null) cartography.request(player, request);
    }

    public void cancelCartography(ServerPlayer player, net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Cancel cancel) {
        if (cartography != null) cartography.cancel(player, cancel);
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
        this.informationCandidates = ServerRuntime.informationCandidates(server);
        this.runtime = runtime;
        movement = new MinecraftMovementPort(this, correction -> MovementCorrectionWindows.record(runtime.acoustics().contextId().value(), correction));
        this.lobbyEntry = lobbyEntry;
        this.participantNames = Map.copyOf(participantNames);
        this.voice = voice;
    }

    @Override public long resolutionNanosPerTick() {
        return Long.getLong("veiled.resolution.nanosPerTick", 5_000_000L);
    }

    @Override public net.methanium.veiled.game.mechanics.resolution.ResolutionObserver resolutionObserver(UUID matchId) {
        return new net.methanium.veiled.game.mechanics.resolution.ResolutionObserver() {
            @Override public void observed(Observation observation) {
                var metrics = net.methanium.veiled.debug.performance.PerformanceRegistry.shared;
                metrics.record(net.methanium.veiled.debug.performance.PerformanceStage.RULE_RESOLUTION, observation.executionNanos());
                metrics.add(net.methanium.veiled.debug.performance.PerformanceCounter.RULE_CANDIDATES_PROCESSED, observation.candidatesProcessed());
                if (observation.timeOverrun()) metrics.add(net.methanium.veiled.debug.performance.PerformanceCounter.RULE_PUMP_OVERRUN, 1);
                switch (observation.status()) {
                    case DEFERRED -> metrics.add(net.methanium.veiled.debug.performance.PerformanceCounter.RULE_PUMP_DEFERRED, 1);
                    case WAITING_FOR_PROMPT -> metrics.add(net.methanium.veiled.debug.performance.PerformanceCounter.RULE_PUMP_PROMPT_WAIT, 1);
                    case FAILED -> metrics.add(net.methanium.veiled.debug.performance.PerformanceCounter.RULE_PUMP_FAILED, 1);
                    default -> { }
                }
            }
            @Override public void failed(Failure failure) {
                net.methanium.veiled.server.ServerRuntime.recordResolutionFailure(server, matchId, failure);
            }
        };
    }

    public long currentTick() { return server.getTickCount(); }

    @Override
    public void requireOwnerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Match mutations require the server thread");
    }

    private RuntimeMap runtimeMap() { return runtime.world(); }
    public net.methanium.veiled.map.model.MapDefinition runtimeDefinition() { return runtime.world().definition(); }
    public net.methanium.veiled.position.boundary.CompiledBoundaryVolume mapBoundary() { return runtime.mapBoundary(); }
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

    public net.methanium.veiled.spatial.SpatialContextView spatialContext() {
        var map = runtimeDefinition();
        return new net.methanium.veiled.spatial.SpatialContextView(acoustics().contextId(),
            net.methanium.veiled.spatial.SpatialContextKind.MATCH, runtimeWorldId(), map.id(), map.revision(), map.artifactRevision());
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
        moveToTimeMarker(ClockTimeMarkers.NIGHT);
    }

    private void moveToTimeMarker(net.minecraft.resources.ResourceKey<net.minecraft.world.clock.ClockTimeMarker> marker) {
        MapClock mapClock = mapClock();
        var manager = mapClock.level().clockManager();
        manager.setPaused(mapClock.clock(), false);
        manager.moveToTimeMarker(mapClock.clock(), marker);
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
        moveToTimeMarker(ClockTimeMarkers.DAY);
    }

    @Override
    public MatchPresentation presentation(GameSession session) {
        return new MinecraftPresentation(session, server, this, voice);
    }

    @Override
    public MatchViews views(GameSession session) {
        if (viewPublisher == null) viewPublisher = new MatchViewPublisher(session, this, player ->
            net.methanium.veiled.server.ServerRuntime.get(server).observerInteractions().capture(player));
        return viewPublisher;
    }

    public MatchViewPublisher viewPublisher() { return viewPublisher; }

    public void initializeParticipant(UUID id, PositionRegion house) {
        ServerPlayer player = player(id);
        if (player == null) return;
        PlayerSafetyPolicy.initializeNewMatch(player);
        player.setGameMode(GameType.ADVENTURE);
        var manager = net.methanium.veiled.server.ServerRuntime.find(server);
        if (manager != null) manager.scenes().leave(player);
        else net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).transitioning(player);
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
        if (!tryReleaseParticipant(id)) throw new IllegalStateException("Participant destination remains pending");
    }

    public Optional<CompletableFuture<?>> releaseProgress() {
        if (participantCheckpoints.isEmpty()) return Optional.empty();
        return Optional.of(CompletableFuture.anyOf(participantCheckpoints.values().stream()
            .map(receipt -> receipt.workerFinished().toCompletableFuture())
            .toArray(CompletableFuture[]::new)));
    }

    @Override
    public boolean tryReleaseParticipant(UUID id) {
        var storage = MinecraftPlayerDataSave.forServer(server);
        var persistence = storage.veiled$persistence();
        var checkpoint = participantCheckpoints.get(id);
        ServerPlayer player = player(id);
        if (checkpoint != null) {
            if (!checkpoint.workerFinished().toCompletableFuture().isDone()) return false;
            try {
                checkpoint.committed().toCompletableFuture().join();
            } catch (CompletionException failure) {
                participantCheckpoints.put(id, persistence.retry(checkpoint));
                throw failure;
            }
            participantCheckpoints.remove(id);
            if (player == null || (checkpoint.identity().connectionGeneration() == storage.veiled$connectionGeneration(player)
                    && permanentPlacement(player))) return true;
        }
        if (player != null && player.connection != null && !persistence.canSubmitRelease()) return false;

        lanternLights.removePlayer(id, runtimeLevel());
        if (navigation != null) navigation.forget(id);
        if (player == null) return true;
        PlayerSafetyPolicy.enforce(player);
        InventoryPolicy.clear(player);
        player.setGameMode(GameType.ADVENTURE);
        lobbyEntry.accept(player);
        ServerPlayer current = player(id);
        if (current != player) return false;
        if (!permanentPlacement(player)) return false;
        if (player.connection == null) return true;

        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.PARTICIPANT_SAVE)) {
            storage.veiled$submit(player, SavePurpose.RELEASE).ifPresent(receipt -> participantCheckpoints.put(id, receipt));
        }
        return false;
    }

    private boolean permanentPlacement(ServerPlayer player) {
        return !net.methanium.veiled.infrastructure.world.runtime.RuntimeDimensionIds.isRuntime(player.level())
            && server.getLevel(player.level().dimension()) == player.level();
    }

    @Override
    public String runtimeWorldId() { return runtimeMap().level().dimension().identifier().toString(); }

    @Override public net.methanium.veiled.game.items.photography.PhotographRepository photographRepository(UUID matchId) {
        var photographs = net.methanium.veiled.server.ServerRuntime.get(server).maps().photographs();
        return new net.methanium.veiled.server.photography.PhotoStorageLease(
            new net.methanium.veiled.server.photography.PhotographStore(photographs, matchId));
    }
}
