package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.spatial.acoustic.AcousticVoiceMix;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticPairProjection.Branch;
import java.util.UUID;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldKey;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldRequest;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticTraversal;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticTraversal;
import net.methanium.veiled.server.spatial.VoiceAudience;
import net.minecraft.server.level.ServerPlayer;

// One union of current source and target requests, with independent traversal and search budgets.
final class TerminalAcousticPlan {
    private record BranchKey(AcousticMode mode, AcousticListeningProfile profile, int budget) {}

    private final Map<BranchKey, AcousticPlayerLocator> locators = new HashMap<>();
    private Set<Long> locatedChunks;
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

    AcousticPairPublisher.Capture capture(VoiceAudience audience, AcousticTopology topology, PortalStateTracker portals,
            Set<Long> chunks, IndexedAcousticTraversal traversal, AcousticFieldCache cache, double progress) {
        if (locatedChunks != chunks) {
            locators.clear();
            locatedChunks = chunks;
        }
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
        var usedBranches = new HashSet<BranchKey>();
        for (var profile : AcousticListeningProfile.values()) {
            var listeners = profile == AcousticListeningProfile.PARTICIPANT ? participants : observers;
            if (listeners.isEmpty()) continue;
            if (sourceMode != null && progress < 1) source.add(branch(all, sourceMode, profile, profile.maxCost(),
                topology, portals, chunks, traversal, profile == AcousticListeningProfile.PARTICIPANT ? ordinarySpeakers : allIds,
                listeners, cache, requests, usedBranches));
            target.add(branch(all, AcousticMode.DAY, profile, outerCost, topology, portals, chunks, traversal,
                allIds, listeners, cache, requests, usedBranches));
        }
        locators.keySet().retainAll(usedBranches);
        var input = new AcousticPairProjection(participants, allIds, source, target, Map.of(),
            new AcousticPairProjection.Terminal(clearCost, outerCost, farAlpha, progress));
        return new AcousticPairPublisher.Capture(input, requests);
    }

    private static HashSet<UUID> ids(List<ServerPlayer> players) {
        return players.stream().map(ServerPlayer::getUUID).collect(java.util.stream.Collectors.toCollection(HashSet::new));
    }

    private Branch branch(List<ServerPlayer> all, AcousticMode mode, AcousticListeningProfile profile, int budget,
            AcousticTopology topology, PortalStateTracker portals, Set<Long> chunks, IndexedAcousticTraversal traversal,
            Set<UUID> speakers, Set<UUID> listeners, AcousticFieldCache cache, List<AcousticFieldRequest> requests,
            Set<BranchKey> usedBranches) {
        var branchKey = new BranchKey(mode, profile, budget);
        usedBranches.add(branchKey);
        var locator = locators.computeIfAbsent(branchKey, ignored ->
            new AcousticPlayerLocator(topology, new AcousticTraversal(topology, portals, chunks), profile));
        var locations = new HashMap<UUID, AcousticLocation>();
        var keys = new HashMap<UUID, AcousticFieldKey>();
        for (var player : all) {
            var location = locator.locate(player, mode);
            if (location == null) continue;
            if (profile.requiresSameNightRoom() && mode == AcousticMode.NIGHT) {
                var physical = topology.roomAt(player.blockPosition());
                if (physical == null) physical = locator.physicalOverlapRoom(player, mode);
                if (physical == null || !physical.equals(topology.roomAt(location.pos()))) continue;
            }
            locations.put(player.getUUID(), location);
            if (!speakers.contains(player.getUUID())) continue;
            var ordinary = cache.key(location, mode, profile, portals.revision());
            var key = new AcousticFieldKey(ordinary.source(), location.medium(), mode, profile,
                ordinary.geometryGeneration(), ordinary.portalRevision(), budget);
            keys.put(player.getUUID(), key);
        }
        var listenerCells = AcousticFieldCache.listenerCells(locations, listeners::contains);
        keys.values().forEach(key -> requests.add(cache.request(key, traversal, listenerCells)));
        locator.retainPlayers(locations.keySet());
        boolean sameRoom = mode == AcousticMode.NIGHT && profile.requiresSameNightRoom();
        return new Branch(profile, budget, sameRoom, AcousticPairProjection.captureEndpoints(topology, locations, sameRoom), listeners, keys);
    }
}
