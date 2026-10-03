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
    private record SourceKey(AcousticLocation source, long portalRevision) {}
    private final Map<SourceKey, AcousticDistanceField> fields = new HashMap<>();
    private volatile AcousticVoiceSnapshot voiceSnapshot = AcousticVoiceSnapshot.empty();

    public AcousticRuntime(ServerLevel level, AcousticTopology topology) {
        this.level = level;
        this.topology = topology;
        portals = new PortalStateTracker(level, topology);
        locator = new AcousticPlayerLocator(topology);
        pathfinder = new AcousticPathfinder(topology, portals);
    }

    public void tick(Collection<ServerPlayer> players) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Acoustic tick requires the server thread");
        portals.tick();
        locations.clear();
        Set<UUID> participants = new HashSet<>();
        for (ServerPlayer player : players) {
            participants.add(player.getUUID());
            if (player.level() != level) continue;
            AcousticLocation location = locator.locate(player);
            if (location != null) locations.put(player.getUUID(), location);
        }
        locator.retainPlayers(locations.keySet());
        Set<SourceKey> current = new HashSet<>();
        locations.values().forEach(location -> current.add(new SourceKey(location, portals.revision())));
        fields.keySet().retainAll(current);
        current.forEach(key -> fields.computeIfAbsent(key, ignored -> pathfinder.search(key.source())));
        Map<UUID, Set<UUID>> audible = new HashMap<>();
        locations.forEach((speaker, source) -> {
            var field = fields.get(new SourceKey(source, portals.revision()));
            Set<UUID> listeners = new HashSet<>();
            locations.forEach((listener, target) -> {
                if (speaker.equals(listener)) return;
                if (source.medium() != target.medium()) return;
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
        // No voice-locator doorway fallback here: boundary cells are invalid at night.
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
    public AcousticVoiceSnapshot voiceSnapshot() { return voiceSnapshot; }
    public long portalRevision() { return portals.revision(); }
    public AcousticPathTrace trace(UUID speaker, UUID listener) {
        var source = locations.get(speaker);
        var target = locations.get(listener);
        if (source == null || target == null) return AcousticPathTrace.blocked();
        return pathfinder.trace(source, target);
    }
    public int cost(UUID speaker, UUID listener) {
        var source = locations.get(speaker);
        var target = locations.get(listener);
        if (source == null || target == null || source.medium() != target.medium()) return AcousticConstants.IMPASSABLE;
        var field = fields.get(new SourceKey(source, portals.revision()));
        return field == null ? AcousticConstants.IMPASSABLE : field.costAt(target.pos());
    }
}
