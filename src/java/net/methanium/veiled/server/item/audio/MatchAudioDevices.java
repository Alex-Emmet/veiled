package net.methanium.veiled.server.item.audio;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.game.session.random.RandomDomain;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.voice.DeviceVoiceRouting;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.item.ItemStackAdapter;
import net.methanium.veiled.server.item.physical.MatchPhysicalAccess;
import net.methanium.veiled.server.spatial.VoiceRoutingRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public final class MatchAudioDevices {
    public static final int MAX_ENDPOINTS = 16;
    private static final int MAX_BUGS = MAX_ENDPOINTS - MatchTapeRecorders.MAX_ACTIVE;
    private static final double RANGE = 32;
    private static final double MIN_AIM = Math.cos(Math.toRadians(30));
    private static final double MAX_WHISPER_CAPTURE_RANGE = 6;

    private record Bug(UUID owner, ItemKind kind, int frequency, long revision, boolean active) {
        boolean allows(UUID player) {
            return kind == ItemKind.PUBLIC_BUG || owner.equals(player);
        }
    }

    private record Signal(UUID bug, int strength, int clarity) {}
    private record Display(int frequency, int strength, int clarity) {}

    private final GameSession session;
    private final ServerLevel level;
    private final AcousticRuntime acoustics;
    private final UUID serverId;
    private final Map<UUID, Integer> tuning = new HashMap<>();
    private final Map<UUID, Bug> bugs = new HashMap<>();
    private final Map<UUID, Display> showingSignal = new HashMap<>();
    private final MatchTapeRecorders recorders;
    private final DeviceMounts mounts;
    private long revision;
    private boolean closed;

    public MatchAudioDevices(GameSession session, ServerLevel level, AcousticRuntime acoustics) {
        this.session = session;
        this.level = level;
        this.acoustics = acoustics;
        serverId = VoiceRoutingRegistry.forServer(level.getServer()).snapshot().serverId();
        mounts = new DeviceMounts(level);
        recorders = new MatchTapeRecorders(serverId, session.matchId().value());
        session.items().beforeDeviceCommit(this::invalidateRoutes);
    }

    public boolean canPlant() {
        return !closed && bugs.size() < MAX_BUGS;
    }

    public DeviceMounts mounts() {
        return mounts;
    }

    public void plant(MatchItem item, ServerPlayer planter) {
        int frequency = session.random(RandomDomain.DEVICE_FREQUENCY)
            .betweenInclusive(RadioFrequency.MINIMUM, RadioFrequency.MAXIMUM);
        bugs.put(item.id(), new Bug(planter.getUUID(), item.kind(), frequency, ++revision, true));
        feedback(planter, "message.veiled.device.bug_active", RadioFrequency.display(frequency));
    }

    public void remove(UUID item) {
        bugs.remove(item);
        recorders.remove(item);
        DeviceVoiceRouting.revoke(serverId, item);
    }

    public boolean useMounted(ServerPlayer player, MatchItem item, DeviceMounts.Mount mount, boolean playback) {
        if (!mount.owner().equals(player.getUUID())) return false;
        if (item.kind() == ItemKind.TAPE_RECORDER) return recorders.use(player, item, playback);

        var bug = bugs.get(item.id());
        if (playback || bug == null) return false;

        boolean active = !bug.active();
        bugs.put(item.id(), new Bug(bug.owner(), bug.kind(), bug.frequency(), ++revision, active));
        DeviceVoiceRouting.revoke(serverId, item.id());
        if (active) feedback(player, "message.veiled.device.bug_active", RadioFrequency.display(bug.frequency()));
        else feedback(player, "message.veiled.device.bug_inactive");
        return true;
    }

    public boolean use(ServerPlayer player, InteractionHand hand) {
        var kind = VeiledItems.kind(player.getItemInHand(hand).getItem());
        if (kind == ItemKind.TAPE_RECORDER) {
            var recorder = held(player, hand, session, kind);
            return recorder != null && recorders.use(player, recorder, player.isShiftKeyDown());
        }
        if (kind != ItemKind.WAVEWATCHER) return false;

        var item = held(player, hand, session, kind);
        if (item == null) return false;
        int next = RadioFrequency.step(frequency(item.id()), player.isShiftKeyDown());
        tuning.put(item.id(), next);
        DeviceVoiceRouting.revokeRadioListener(serverId, player.getUUID());
        feedback(player, "message.veiled.device.frequency", RadioFrequency.display(next));
        return true;
    }

    public void tick() {
        if (closed) return;
        var manager = ServerRuntime.get(level.getServer());
        var voice = VoiceRoutingRegistry.forServer(level.getServer()).snapshot();
        var players = new HashMap<UUID, ServerPlayer>();
        var epochs = new HashMap<UUID, Long>();
        var positions = new HashMap<UUID, Vec3>();
        for (var entry : voice.connections().entrySet()) {
            var member = entry.getValue();
            if (entry.getKey() instanceof ServerPlayer player && member.status() == SpatialVoiceSnapshot.Status.ACTIVE
                    && member.role() == SpatialVoiceSnapshot.Role.PARTICIPANT
                    && acoustics.contextId().equals(member.contextId())
                    && MatchPhysicalAccess.duringFreeDay(manager, session, player)) {
                players.put(member.playerId(), player);
                epochs.put(member.playerId(), member.epoch());
                positions.put(member.playerId(), player.position());
            }
        }

        mounts.refresh();
        var endpoints = new HashMap<UUID, BlockPos>();
        var bugPositions = new HashMap<UUID, Vec3>();
        for (var entry : bugs.entrySet()) {
            var bug = entry.getValue();
            var mount = mounts.available(entry.getKey());
            if (!bug.active() || bug.kind() == ItemKind.PRIVATE_BUG && !players.containsKey(bug.owner())
                    || mount == null || !entry.getKey().equals(session.items().occupant(mount.location()))) continue;

            bugPositions.put(entry.getKey(), mount.audioPoint());
            endpoints.put(entry.getKey(), acousticCell(mount.audioPoint()));
        }

        recorders.endpoints(players, session, mounts, this::acousticCell, endpoints);
        var audiences = acoustics.deviceAudience(endpoints, this::invalidateRoutes);
        var listeners = new HashMap<UUID, Map<UUID, Integer>>();
        var receiving = new HashMap<UUID, Display>();
        for (var player : players.values()) {
            var item = held(player, InteractionHand.MAIN_HAND, session, ItemKind.WAVEWATCHER);
            if (item == null) item = held(player, InteractionHand.OFF_HAND, session, ItemKind.WAVEWATCHER);
            if (item == null) continue;

            int frequency = frequency(item.id());
            var signal = bestSignal(player, frequency, bugPositions);
            if (signal != null) {
                listeners.computeIfAbsent(signal.bug(), ignored -> new HashMap<>()).put(player.getUUID(), signal.clarity());
            }
            var display = new Display(frequency, signal == null ? 0 : signal.strength(), signal == null ? 0 : signal.clarity());
            var previous = showingSignal.get(player.getUUID());
            if (previous == null || previous.frequency() != frequency || previous.clarity() != display.clarity()
                    || session.currentTick() % 10 == 0) {
                feedback(player, "message.veiled.device.signal", RadioFrequency.display(frequency), display.strength(), display.clarity());
            }
            receiving.put(player.getUUID(), display);
        }
        for (UUID previous : showingSignal.keySet()) {
            if (receiving.containsKey(previous)) continue;
            var player = level.getServer().getPlayerList().getPlayer(previous);
            if (player != null) player.connection.send(new ClientboundSetActionBarTextPacket(Component.empty()));
        }
        showingSignal.clear();
        showingSignal.putAll(receiving);

        var routes = new HashMap<UUID, DeviceVoiceRouting.Route>();
        listeners.forEach((id, recipients) -> {
            var audience = audiences.get(id);
            if (audience == null || audience.speakers().isEmpty()) return;

            var bug = bugs.get(id);
            routes.put(id, DeviceVoiceRouting.Route.radio(bug.revision(), bug.frequency(), audience.speakers(),
                whispers(bugPositions.get(id), audience.speakers(), players), recipients));
        });
        recorders.routes(audiences, (pos, speakers) -> whispers(pos, speakers, players), routes);
        if (routes.isEmpty()) invalidateRoutes();
        else DeviceVoiceRouting.publish(serverId,
            new DeviceVoiceRouting.Snapshot(session.matchId().value(), acoustics.contextId(), epochs, routes, positions));
    }

    private Signal bestSignal(ServerPlayer player, int frequency, Map<UUID, Vec3> endpoints) {
        Signal best = null;
        double bestPower = 0;
        var eye = player.getEyePosition();
        var facing = player.getViewVector(1);
        for (var entry : endpoints.entrySet()) {
            var bug = bugs.get(entry.getKey());
            if (bug == null || !bug.allows(player.getUUID())) continue;

            int clarity = RadioFrequency.clarity(frequency, bug.frequency());
            double power = signalPower(eye, facing, entry.getValue()) * (clarity / 100.0);
            if (power == 0) continue;
            if (power > bestPower || best != null && power == bestPower && entry.getKey().compareTo(best.bug()) < 0) {
                best = new Signal(entry.getKey(), Math.max(1, (int) Math.round(power * 100)), clarity);
                bestPower = power;
            }
        }
        return best;
    }

    static double signalPower(Vec3 eye, Vec3 facing, Vec3 target) {
        var delta = target.subtract(eye);
        double distance = delta.length();
        if (distance >= RANGE) return 0;
        if (distance == 0) return 1;

        double aim = facing.dot(delta.scale(1 / distance));
        return aim < MIN_AIM ? 0 : (1 - distance / RANGE) * aim;
    }

    private BlockPos acousticCell(Vec3 source) {
        var cell = BlockPos.containing(source);
        var type = acoustics.topology().typeAt(cell);
        if (type != AcousticCellType.SOLID) return cell;

        BlockPos best = cell;
        double distance = Double.POSITIVE_INFINITY;
        for (var direction : Direction.values()) {
            var neighbor = cell.relative(direction);
            var neighborType = acoustics.topology().typeAt(neighbor);
            if (neighborType != AcousticCellType.AIR && neighborType != AcousticCellType.PORTAL
                    || level.getChunkSource().getChunkNow(neighbor.getX() >> 4, neighbor.getZ() >> 4) == null) continue;

            var center = Vec3.atCenterOf(neighbor);
            double candidate = source.distanceToSqr(center);
            if (candidate >= distance || level.clip(new ClipContext(source, center,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty())).getType()
                    != HitResult.Type.MISS) continue;

            best = neighbor;
            distance = candidate;
        }
        return best;
    }

    private Set<UUID> whispers(Vec3 target, Set<UUID> speakers, Map<UUID, ServerPlayer> players) {
        var result = new HashSet<UUID>();
        double distance = Math.min(MAX_WHISPER_CAPTURE_RANGE, DeviceVoiceRouting.whisperDistance(serverId));
        if (!(distance > 0)) return Set.of();

        for (UUID speaker : speakers) {
            var player = players.get(speaker);
            if (player == null || player.getEyePosition().distanceToSqr(target) > distance * distance) continue;

            var hit = level.clip(new ClipContext(player.getEyePosition(), target, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player));
            if (hit.getType() == HitResult.Type.MISS) result.add(speaker);
        }
        return result;
    }

    public void invalidateRoutes() {
        DeviceVoiceRouting.invalidate(serverId);
    }

    public void close() {
        if (!closed) {
            closed = true;
            DeviceVoiceRouting.clear(serverId);
            recorders.close();
            mounts.close();
            bugs.clear();
            tuning.clear();
            showingSignal.clear();
        }
    }

    private int frequency(UUID item) {
        return tuning.getOrDefault(item, RadioFrequency.MINIMUM);
    }

    public static boolean isMountable(ItemKind kind) {
        return isBug(kind) || kind == ItemKind.TAPE_RECORDER;
    }

    public static boolean isBug(ItemKind kind) {
        return kind == ItemKind.PUBLIC_BUG || kind == ItemKind.PRIVATE_BUG;
    }

    public static MatchItem held(ServerPlayer player, InteractionHand hand, GameSession session, ItemKind kind) {
        var stack = player.getItemInHand(hand);
        if (VeiledItems.kind(stack.getItem()) != kind) return null;
        int slot = hand == InteractionHand.MAIN_HAND ? player.getInventory().getSelectedSlot() : Inventory.SLOT_OFFHAND;
        var item = new ItemStackAdapter().validate(stack, session.matchId().value(), session.items());
        return item != null && item.location().equals(new ItemLocation.Held(player.getUUID(), slot)) ? item : null;
    }

    public static void feedback(ServerPlayer player, String key, Object... args) {
        player.connection.send(new ClientboundSetActionBarTextPacket(Component.translatable(key, args)));
    }
}
