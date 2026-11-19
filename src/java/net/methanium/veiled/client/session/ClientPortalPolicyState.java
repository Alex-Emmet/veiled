package net.methanium.veiled.client.session;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.*;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.infrastructure.acoustic.runtime.DoorGeometry;
import net.methanium.veiled.infrastructure.acoustic.access.DoorSide;
import net.methanium.veiled.infrastructure.acoustic.access.DoorSpaceResolver;
import net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;

public final class ClientPortalPolicyState {
    private static UUID activeMatch;
    private static Identifier activeDimension;
    private static PortalInteractionSnapshotPayload snapshot;

    private ClientPortalPolicyState() {}

    public static void matchLoading(UUID match, Identifier dimension) {
        activeMatch = match;
        activeDimension = dimension;
        snapshot = null;
    }

    public static boolean isMatchWorld(net.minecraft.client.multiplayer.ClientLevel level) {
        return activeMatch != null && activeDimension != null
            && level.dimension().identifier().equals(activeDimension);
    }

    public static void receive(PortalInteractionSnapshotPayload next) {
        if (activeMatch == null || !activeMatch.equals(next.matchId())
                || !next.dimension().equals(activeDimension)
                || snapshot != null && next.revision() < snapshot.revision()) return;
        Map<BlockPos, PortalInteractionSnapshotPayload.DoorInteractionRule> entries = new HashMap<>();
        for (var rule : next.doors()) if (entries.putIfAbsent(rule.lowerPosition(), rule) != null) return;
        snapshot = next;
    }

    public static PortalInteractionSnapshotPayload current() {
        var level = Minecraft.getInstance().level;
        return snapshot != null && level != null && isMatchWorld(level) ? snapshot : null;
    }

    public static PortalInteractionSnapshotPayload.DoorInteractionRule door(BlockPos lower) {
        var policy = current();
        return policy == null ? null : policy.doors().stream()
            .filter(rule -> rule.lowerPosition().equals(lower)).findFirst().orElse(null);
    }

    public static boolean mayUse(Player player, PortalInteractionSnapshotPayload.DoorInteractionRule rule,
            net.minecraft.world.level.block.state.BlockState state) {
        var policy = current();
        if (policy == null || policy.nightLocked()) return false;
        if (policy.phase() != net.methanium.veiled.game.session.state.MatchPhase.FREE_DAY) return true;
        if (policy.administratorBypass() || rule.ownerOverride() || rule.breached()) return true;
        try {
            if (DoorGeometry.closedPanelFace(state) != rule.closedPanelFace()) return false;
            var geometry = DoorGeometry.panelGeometry(state, true);
            DoorSide side = DoorSpaceResolver.classify(player.getBoundingBox(), rule.lowerPosition(),
                rule.exterior(), geometry.bounds());
            return switch (side) {
                case INTERIOR -> rule.interiorRoomOwned();
                case EXTERIOR -> rule.exteriorRoomOwned();
                case OVERLAPPING -> false;
            };
        } catch (IllegalArgumentException malformed) { return false; }
    }

    public static void clear() {
        activeMatch = null;
        activeDimension = null;
        snapshot = null;
    }
}
