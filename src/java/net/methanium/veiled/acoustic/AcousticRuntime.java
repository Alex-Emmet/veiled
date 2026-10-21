package net.methanium.veiled.acoustic;

import java.util.Collection;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import net.methanium.veiled.voice.VeiledVoiceRouting;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

public final class AcousticRuntime {
    private final ServerLevel level;
    private final AcousticTopology topology;
    private final PortalStateTracker portals;
    private final AcousticPlayerLocator locator;
    private final AcousticPathfinder pathfinder;
    private final Map<UUID, AcousticLocation> locations = new HashMap<>();
    private record SourceKey(AcousticLocation source, long portalRevision, AcousticMode mode) {}
    private AcousticMode mode = AcousticMode.DAY;
    private final Map<SourceKey, AcousticDistanceField> fields = new HashMap<>();
    private volatile AcousticVoiceSnapshot voiceSnapshot = AcousticVoiceSnapshot.empty();

    public AcousticRuntime(ServerLevel level, AcousticTopology topology) {
        this.level = level;
        this.topology = topology;
        portals = new PortalStateTracker(level, topology);
        var traversal = new AcousticTraversal(topology, portals);
        locator = new AcousticPlayerLocator(topology, traversal);
        pathfinder = new AcousticPathfinder(traversal);
    }

    public void tick(Collection<ServerPlayer> players, AcousticMode nextMode) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Acoustic tick requires the server thread");
        if (mode != nextMode) {
            mode = nextMode;
            fields.clear();
            Set<UUID> participants = new HashSet<>();
            players.forEach(player -> participants.add(player.getUUID()));
            voiceSnapshot = new AcousticVoiceSnapshot(participants, Map.of());
            VeiledVoiceRouting.publish(voiceSnapshot);
        }
        portals.tick();
        locations.clear();
        Set<UUID> participants = new HashSet<>();
        for (ServerPlayer player : players) {
            participants.add(player.getUUID());
            if (player.level() != level) continue;
            AcousticLocation location = locator.locate(player, mode);
            if (location == null) continue;
            if (mode == AcousticMode.NIGHT) {
                AcousticRoomId physical = topology.nightRooms().roomAt(player.blockPosition());
                if (physical == null) physical = locator.physicalOverlapRoom(player, mode);
                if (physical == null || !physical.equals(topology.nightRooms().roomAt(location.pos()))) continue;
            }
            locations.put(player.getUUID(), location);
        }
        locator.retainPlayers(locations.keySet());
        Set<SourceKey> current = new HashSet<>();
        locations.values().forEach(location -> current.add(new SourceKey(location, portals.revision(), mode)));
        fields.keySet().retainAll(current);
        current.forEach(key -> fields.computeIfAbsent(key, ignored -> pathfinder.search(key.source(), key.mode())));
        Map<UUID, Set<UUID>> audible = new HashMap<>();
        locations.forEach((speaker, source) -> {
            var field = fields.get(new SourceKey(source, portals.revision(), mode));
            Set<UUID> listeners = new HashSet<>();
            locations.forEach((listener, target) -> {
                if (speaker.equals(listener)) return;
                if (source.medium() != target.medium()) return;
                if (mode == AcousticMode.NIGHT && !sameNightRoom(source, target)) return;
                if (field.costAt(target.pos()) <= AcousticConstants.MAX_HEARING_COST)
                    listeners.add(listener);
            });
            audible.put(speaker, listeners);
        });
        voiceSnapshot = new AcousticVoiceSnapshot(participants, audible);
        VeiledVoiceRouting.publish(voiceSnapshot);
    }

    public AcousticRoomId locateNightRoom(ServerPlayer player) {
        if (player.level() != level) return null;
        // No voice-locator fallback: only published room membership counts here.
        BlockPos body = player.blockPosition();
        return topology.nightRooms().roomAt(body);
    }

    public boolean occupiesNightRoom(ServerPlayer player, AcousticRoomId required) {
        if (player.level() != level) return false;
        return NightMovementBoundary.belongsToRoom(topology, BlockPos.containing(player.position()), required)
            && NightMovementBoundary.belongsToRoom(topology,
                BlockPos.containing(player.position().add(0, nightBodyOffset(player), 0)), required);
    }

    public boolean movementStayedInNightRoom(Vec3 from, Vec3 to, AcousticRoomId required) {
        return NightMovementBoundary.segmentStaysInRoom(topology, from, to, required);
    }

    public static double nightBodyOffset(ServerPlayer player) {
        return Math.min(player.getBbHeight() * 0.75, player.getEyeHeight());
    }
    public AcousticTopology topology() { return topology; }
    public AcousticMode mode() { return mode; }
    public AcousticVoiceSnapshot voiceSnapshot() { return voiceSnapshot; }
    public long portalRevision() { return portals.revision(); }
    public PortalRuntimeState portalState(BlockPos pos) { return portals.stateAt(pos); }
    public AcousticPathTrace trace(UUID speaker, UUID listener) {
        var source = locations.get(speaker);
        var target = locations.get(listener);
        if (source == null || target == null) return AcousticPathTrace.blocked();
        if (mode == AcousticMode.NIGHT && !sameNightRoom(source, target)) return AcousticPathTrace.blocked();
        return pathfinder.trace(source, target, mode);
    }
    public int cost(UUID speaker, UUID listener) {
        var source = locations.get(speaker);
        var target = locations.get(listener);
        if (source == null || target == null || source.medium() != target.medium()) return AcousticConstants.IMPASSABLE;
        if (mode == AcousticMode.NIGHT && !sameNightRoom(source, target)) return AcousticConstants.IMPASSABLE;
        var field = fields.get(new SourceKey(source, portals.revision(), mode));
        return field == null ? AcousticConstants.IMPASSABLE : field.costAt(target.pos());
    }

    private boolean sameNightRoom(AcousticLocation source, AcousticLocation target) {
        AcousticRoomId room = topology.nightRooms().roomAt(source.pos());
        return room != null && room.equals(topology.nightRooms().roomAt(target.pos()));
    }
}
