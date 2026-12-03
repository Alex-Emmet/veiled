package net.methanium.veiled.client.session;

import net.methanium.veiled.spatial.portal.PortalInteractionRule;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.infrastructure.acoustic.runtime.DoorGeometry;
import net.methanium.veiled.infrastructure.acoustic.access.DoorSide;
import net.methanium.veiled.infrastructure.acoustic.access.DoorSpaceResolver;
import net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;

public final class ClientPortalPolicyState {
    private static UUID activeMatch;
    private static Identifier activeDimension;
    private record Installed(PortalInteractionSnapshotPayload snapshot,
            Map<BlockPos, PortalInteractionRule> byPosition) {}

    private static Installed installed;
    private static net.methanium.veiled.network.payload.match.MatchClientLoadingPayload loading;

    private ClientPortalPolicyState() {}

    public static void loading(net.methanium.veiled.network.payload.match.MatchClientLoadingPayload next) {
        if (next.equals(loading)) return;
        var dimension = Identifier.parse(next.dimension());
        if (!next.matchId().equals(activeMatch) || !dimension.equals(activeDimension)) matchLoading(next.matchId(), dimension);
        loading = next;
    }

    public static void matchLoading(UUID match, Identifier dimension) {
        ClientPortalPages.clear();
        loading = null;
        pageMode(match, dimension);
    }

    static boolean acceptsPageMatch(UUID match) {
        return match.equals(activeMatch) || match.equals(ClientAudienceState.matchId());
    }

    static void pageMode(UUID match, Identifier dimension) {
        activeMatch = match;
        activeDimension = dimension;
        installed = null;
    }

    public static void contextChanged() {
        ClientPortalPages.clear();
        installed = null;
        loading = null;
        if (ClientSpatialState.context() == null
                || ClientSpatialState.context().kind() != net.methanium.veiled.spatial.SpatialContextKind.MATCH) {
            activeMatch = null;
            activeDimension = null;
        }
    }

    public static boolean known(BlockPos lower) {
        return !ClientPortalPages.active() || ClientPortalPages.lookup(lower).availability()
            != net.methanium.veiled.spatial.portal.PortalProjectionCache.Availability.UNKNOWN;
    }

    public static boolean isMatchWorld(net.minecraft.client.multiplayer.ClientLevel level) {
        var context = ClientSpatialState.context();
        if (context != null && context.kind() == net.methanium.veiled.spatial.SpatialContextKind.MATCH)
            return level.dimension().identifier().toString().equals(context.dimension());
        return activeMatch != null && activeDimension != null
            && level.dimension().identifier().equals(activeDimension);
    }

    public static void receive(PortalInteractionSnapshotPayload next) {
        if (ClientPortalPages.usesProtocol() || activeMatch == null || !activeMatch.equals(next.matchId())
                || !next.dimension().equals(activeDimension)
                || installed != null && next.revision() < installed.snapshot().revision()) return;
        Map<BlockPos, PortalInteractionRule> entries = new HashMap<>();
        for (var rule : next.doors()) entries.put(rule.lowerPosition(), rule);
        installed = new Installed(next, Map.copyOf(entries));
    }

    public static PortalInteractionSnapshotPayload current() {
        var level = Minecraft.getInstance().level;
        if (ClientPortalPages.active()) {
            var header = ClientPortalPages.current();
            return header == null || level == null || !isMatchWorld(level) ? null
                : new PortalInteractionSnapshotPayload(header.key().matchId(), header.dimension(), header.key().audienceGeneration(),
                    header.phase(), header.nightLocked(), header.administratorEligible(), java.util.List.of());
        }
        return installed != null && level != null && isMatchWorld(level) ? installed.snapshot() : null;
    }

    public static PortalInteractionRule door(BlockPos lower) {
        if (ClientPortalPages.active()) {
            var lookup = ClientPortalPages.lookup(lower);
            if (lookup.availability() != net.methanium.veiled.spatial.portal.PortalProjectionCache.Availability.PROTECTED) return null;
            var geometry = lookup.geometry();
            return new PortalInteractionRule(lower, geometry.exterior(), geometry.closedPanelFace(),
                lookup.ownerOverride(), (lookup.policyFlags() & 2) != 0, (lookup.policyFlags() & 4) != 0, (lookup.policyFlags() & 8) != 0);
        }
        return current() == null ? null : installed.byPosition().get(lower);
    }

    public static boolean mayUse(Player player, PortalInteractionRule rule,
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
        ClientPortalPages.clear();
        loading = null;
        activeMatch = null;
        activeDimension = null;
        installed = null;
    }
}
