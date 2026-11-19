package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldKey;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldRequest;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticTraversal;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticDistanceField;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticTraversal;
import net.methanium.veiled.server.spatial.VoiceAudience;
import net.minecraft.server.level.ServerPlayer;

// One union of current source and target requests, with independent traversal and search budgets.
final class TerminalAcousticPlan {
    private record Branch(AcousticMode mode, AcousticListeningProfile profile, int budget,
            AcousticTopology topology, Map<UUID, AcousticLocation> locations, Set<UUID> speakers,
            Set<UUID> listeners, Map<UUID, AcousticFieldKey> keys) {}
    private final AcousticMode sourceMode;
    private final int clearCost, outerCost;
    private final double farAlpha;

    TerminalAcousticPlan(AcousticMode sourceMode, int clearCost, int outerCost, double farAlpha) {
        new AcousticVoiceMix(-1, 0, -1, clearCost, outerCost, farAlpha, 0);
        this.sourceMode = sourceMode;
        this.clearCost = clearCost;
        this.outerCost = outerCost;
        this.farAlpha = farAlpha;
    }

    AcousticVoiceSnapshot update(VoiceAudience audience, AcousticTopology authored, AcousticTopology current,
            PortalStateTracker portals, Set<Long> chunks, AcousticFieldCache cache, double progress) {
        var all = new ArrayList<ServerPlayer>(audience.participants());
        all.addAll(audience.observers());
        all.addAll(audience.administrators());
        var participants = ids(audience.participants());
        var observers = ids(audience.observers());
        observers.addAll(ids(audience.administrators()));
        var administrators = ids(audience.administrators());
        var ordinarySpeakers = new HashSet<>(participants);
        ordinarySpeakers.addAll(administrators);
        var allIds = ids(all);
        var requests = new ArrayList<AcousticFieldRequest>();
        var source = new ArrayList<Branch>();
        var target = new ArrayList<Branch>();
        for (var profile : AcousticListeningProfile.values()) {
            var listeners = profile == AcousticListeningProfile.PARTICIPANT ? participants : observers;
            if (sourceMode != null && progress < 1) source.add(branch(all, sourceMode, profile, profile.maxCost(),
                authored, current, portals, chunks, profile == AcousticListeningProfile.PARTICIPANT ? ordinarySpeakers : allIds,
                listeners, cache, requests));
            target.add(branch(all, AcousticMode.DAY, profile, outerCost, authored, current, portals, chunks,
                allIds, listeners, cache, requests));
        }
        var fields = cache.plan(requests, portals.revision());
        var audible = new HashMap<UUID, Set<UUID>>();
        var mixes = new HashMap<UUID, Map<UUID, AcousticVoiceMix>>();
        for (UUID speaker : allIds) for (UUID listener : allIds) {
            if (speaker.equals(listener)) continue;
            var profile = participants.contains(listener) ? AcousticListeningProfile.PARTICIPANT : AcousticListeningProfile.OBSERVER;
            int sourceCost = cost(source, fields, speaker, listener);
            int targetCost = cost(target, fields, speaker, listener);
            var mix = new AcousticVoiceMix(sourceCost, profile.maxCost(), targetCost, clearCost, outerCost, farAlpha, progress);
            mixes.computeIfAbsent(speaker, ignored -> new HashMap<>()).put(listener, mix);
            if (mix.gain() > 0) audible.computeIfAbsent(speaker, ignored -> new HashSet<>()).add(listener);
        }
        return new AcousticVoiceSnapshot(participants, audible, Set.of(), mixes);
    }

    private static HashSet<UUID> ids(List<ServerPlayer> players) {
        return players.stream().map(ServerPlayer::getUUID).collect(java.util.stream.Collectors.toCollection(HashSet::new));
    }

    private static Branch branch(List<ServerPlayer> all, AcousticMode mode, AcousticListeningProfile profile, int budget,
            AcousticTopology authored, AcousticTopology current, PortalStateTracker portals, Set<Long> chunks,
            Set<UUID> speakers, Set<UUID> listeners, AcousticFieldCache cache, List<AcousticFieldRequest> requests) {
        var topology = profile == AcousticListeningProfile.PARTICIPANT && mode == AcousticMode.NIGHT ? authored : current;
        var traversal = new AcousticTraversal(topology, portals, chunks);
        var locator = new AcousticPlayerLocator(topology, traversal, profile);
        var indexed = new IndexedAcousticTraversal(topology, portals, chunks);
        var locations = new HashMap<UUID, AcousticLocation>();
        var keys = new HashMap<UUID, AcousticFieldKey>();
        for (var player : all) {
            var location = locator.locate(player, mode);
            if (location == null) continue;
            if (profile.requiresSameNightRoom() && mode == AcousticMode.NIGHT) {
                var physical = topology.nightRooms().roomAt(player.blockPosition());
                if (physical == null || !physical.equals(topology.nightRooms().roomAt(location.pos()))) continue;
            }
            locations.put(player.getUUID(), location);
            if (!speakers.contains(player.getUUID())) continue;
            var ordinary = cache.key(topology.grid().index(location.pos()), location, mode, profile, portals.revision());
            var key = new AcousticFieldKey(ordinary.sourceIndex(), location.medium(), mode, profile,
                ordinary.geometryGeneration(), ordinary.portalRevision(), budget);
            keys.put(player.getUUID(), key);
            requests.add(new AcousticFieldRequest(key, topology.grid(), indexed));
        }
        return new Branch(mode, profile, budget, topology, locations, speakers, listeners, keys);
    }

    private static int cost(List<Branch> branches, Map<AcousticFieldKey, IndexedAcousticDistanceField> fields,
            UUID speaker, UUID listener) {
        for (var branch : branches) {
            if (!branch.speakers().contains(speaker) || !branch.listeners().contains(listener)) continue;
            var from = branch.locations().get(speaker);
            var to = branch.locations().get(listener);
            var key = branch.keys().get(speaker);
            var field = key == null ? null : fields.get(key);
            if (from == null || to == null || field == null || from.medium() != to.medium()) return -1;
            if (branch.profile().requiresSameNightRoom() && branch.mode() == AcousticMode.NIGHT) {
                var room = branch.topology().nightRooms().roomAt(from.pos());
                if (room == null || !room.equals(branch.topology().nightRooms().roomAt(to.pos()))) return -1;
            }
            int cost = field.costAt(to.pos());
            return cost < branch.budget() ? cost : -1;
        }
        return -1;
    }
}
