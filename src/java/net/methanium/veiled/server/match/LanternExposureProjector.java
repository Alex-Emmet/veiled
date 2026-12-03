package net.methanium.veiled.server.match;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload.Anchor;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload.Emitter;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload.Group;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload.ObservedItem;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload.SelfItem;
import net.methanium.veiled.network.payload.gameplay.spatial.LocalLanternProxyPayload.Exposure;
import net.methanium.veiled.server.item.physical.LanternLightManager.HandExposure;
import net.methanium.veiled.server.item.physical.LanternLightManager.LanternFrame;
import net.methanium.veiled.server.item.physical.LanternLightManager.PhysicalSource;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

final class LanternExposureProjector {
    record Projection(List<Emitter> emitters, List<Group> groups) {}

    private LanternExposureProjector() {}

    static Projection project(LanternFrame frame, ServerPlayer recipient, boolean participant) {
        var visible = new HashMap<UUID, Emitter>();
        for (var source : frame.sources().values()) {
            var entity = recipient.level().getEntity(source.entityNetworkId());
            if (entity == null || entity.isRemoved() || !source.entityUuid().equals(entity.getUUID())) continue;
            boolean self = entity == recipient;
            if (self ? !participant || recipient.isSpectator()
                    : entity.isSpectator() || entity.isInvisibleTo(recipient) || !entity.broadcastToPlayer(recipient)
                        || !PlayerLookup.tracking(entity).contains(recipient)) continue;

            var receipt = self ? new SelfItem(source.itemId(), source.itemRevision())
                : new ObservedItem(source.observation());
            visible.put(source.itemId(), new Emitter(source.observation().handle(), source.observation().revision(),
                new Anchor(entity.getUUID(), entity.getId(), source.hand()), receipt, LanternEmitterPayload.LANTERN));
        }

        return completeGroups(frame, visible);
    }

    static Projection completeGroups(LanternFrame frame, Map<UUID, Emitter> visible) {
        var sources = frame.sources().values().stream()
            .sorted(Comparator.comparingInt(PhysicalSource::entityNetworkId).thenComparing(PhysicalSource::itemId))
            .toList();
        var emitters = new ArrayList<Emitter>();
        var groups = new ArrayList<Group>();
        var visited = new HashSet<BlockPos>();
        for (var source : sources) {
            var emitter = visible.get(source.itemId());
            if (!matches(source, emitter)) continue;
            var position = source.proxyPosition();
            if (position == null) {
                if (emitters.size() < LanternEmitterPayload.CAPACITY) emitters.add(emitter);
                continue;
            }
            if (!visited.add(position)) continue;
            var owners = frame.proxyOwners().getOrDefault(position, Set.of());
            if (owners.isEmpty() || emitters.size() + owners.size() > LanternEmitterPayload.CAPACITY
                    || !owners.contains(source.itemId()) || owners.stream().anyMatch(owner -> {
                        var physical = frame.sources().get(owner);
                        return physical == null || !position.equals(physical.proxyPosition()) || !matches(physical, visible.get(owner));
                    })) continue;

            var members = owners.stream().map(visible::get).sorted(Comparator.comparing(Emitter::handle)).toList();
            emitters.addAll(members);
            groups.add(new Group(members.getFirst().handle(), members.stream().mapToLong(Emitter::exposureRevision)
                .max().orElseThrow(), position, members.stream().map(Emitter::handle).toList()));
        }
        return new Projection(List.copyOf(emitters), List.copyOf(groups));
    }

    private static boolean matches(PhysicalSource source, Emitter emitter) {
        if (emitter == null || !source.observation().handle().equals(emitter.handle())
                || source.observation().revision() != emitter.exposureRevision()) return false;
        var anchor = emitter.anchor();
        return source.entityUuid().equals(anchor.entityUuid()) && source.entityNetworkId() == anchor.entityNetworkId()
            && source.hand() == anchor.hand() && switch (emitter.receipt()) {
                case SelfItem item -> source.itemId().equals(item.itemId()) && source.itemRevision() == item.itemRevision();
                case ObservedItem item -> source.observation().equals(item.stamp());
            };
    }

    static List<Exposure> project(LanternFrame frame, List<HandExposure> hands) {
        return hands.stream().map(hand -> {
            var position = hand.proxyPosition();
            var owners = position == null ? Set.of() : frame.proxyOwners().getOrDefault(position, Set.of());
            var projected = new HashSet<UUID>();
            for (var other : hands) {
                if (position != null && position.equals(other.proxyPosition())) projected.add(other.itemId());
            }
            boolean complete = owners.contains(hand.itemId()) && projected.equals(owners);
            return new Exposure(hand.itemId(), hand.itemRevision(), hand.hand(), position, complete);
        }).toList();
    }
}
