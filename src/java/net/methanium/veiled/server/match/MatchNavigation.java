package net.methanium.veiled.server.match;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.position.PositionAssignment;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationGuidancePolicy;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.spatial.PlayerSpatialContexts;
import net.methanium.veiled.server.spatial.SpatialNavigationDelivery;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

public final class MatchNavigation {
    private final MinecraftMatchHost host;
    private final GameSession session;
    private final NavigationTransferData data;
    private final NavigationAccessProjector projector;
    private final SpatialNavigationDelivery delivery;
    private NavigationAccessSnapshot pagedAccess = new NavigationAccessSnapshot(0, false, Set.of());
    private Set<BlockPos> lockedPositions = Set.of();
    private final Map<UUID, PositionTarget> insideMeeting = new HashMap<>();
    public MatchNavigation(MinecraftMatchHost host, GameSession session, NavigationTransferData data) {
        this.host = host; this.session = session; this.data = data;
        var server = host.runtimeLevel().getServer();
        delivery = new SpatialNavigationDelivery(server, ServerRuntime.get(server).spatialContexts(), host.spatialContext(), data);
        projector = new NavigationAccessProjector(pos ->
            MatchPortalStateController.isNightLocked(host.runtimeLevel(), pos));
    }
    public void tick() {
        var players = session.players().stream().map(participant -> host.player(participant.id()))
            .filter(Objects::nonNull).filter(player -> player.level() == host.runtimeLevel()).toList();
        var access = data == null || players.isEmpty() ? pagedAccess
            : data.paged() ? pagedAccess() : projector.forMembers(session, data.metadata().portals());
        delivery.tick(players, ignored -> access);
        var contexts = ServerRuntime.get(host.runtimeLevel().getServer()).spatialContexts();
        for (var player : players) {
            var id = player.getUUID();
            var assignment = session.positionFor(id);
            if (assignment == null || session.positionController().atAssignment(id)
                    || !NavigationGuidancePolicy.active(assignment.kind(), session.phase())) {
                clearGuidance(contexts, player);
                continue;
            }

            var destination = assignment.target().target();
            if (assignment.kind() != PositionKind.MEETING_SEAT) {
                insideMeeting.remove(id);
                String targetId = assignment.kind() == PositionKind.MEETING_AREA
                    ? "MEETING.area" : session.phase().name() + "." + assignment.kind().name();
                contexts.guidance(player, targetId, destination, false, assignmentId(assignment, id));
                continue;
            }

            var meeting = host.runtimeDefinition().meetingArea();
            var anchor = destination.anchor();
            if (meeting == null || !meeting.target().contains(anchor.x(), anchor.y(), anchor.z())) {
                clearGuidance(contexts, player);
                continue;
            }

            var position = player.position();
            if (meeting.target().contains(position.x, position.y, position.z)) insideMeeting.put(id, destination);
            boolean localOnly = destination.equals(insideMeeting.get(id));
            if (!localOnly) insideMeeting.remove(id);
            contexts.guidance(player, localOnly ? "MEETING.MEETING_SEAT" : "MEETING.area",
                localOnly ? destination : meeting.target(), localOnly, localOnly ? null : destinationId("meeting-area", meeting));
        }
    }

    private NavigationAccessSnapshot pagedAccess() {
        var blocked = MatchPortalStateController.lockedPositions(host.runtimeLevel());
        boolean permitted = NavigationGuidancePolicy.permitted(session.phase());
        if (permitted != pagedAccess.permitted() || !blocked.equals(lockedPositions)) {
            pagedAccess = new NavigationAccessSnapshot(Math.incrementExact(pagedAccess.revision()), permitted, Set.of(), blocked);
            lockedPositions = blocked;
        }
        return pagedAccess;
    }

    private void clearGuidance(PlayerSpatialContexts contexts, ServerPlayer player) {
        insideMeeting.remove(player.getUUID());
        contexts.guidance(player, "", null);
    }

    private UUID assignmentId(PositionAssignment assignment, UUID player) {
        var region = assignment.target();
        if (region.objectId() != null) return region.objectId();

        if (assignment.kind() == PositionKind.MEETING_AREA) {
            return destinationId("meeting-area", region);
        }
        if (assignment.kind() == PositionKind.HOUSE) {
            return destinationId("home/" + session.player(player).seatIndex(), region);
        }
        if (assignment.kind() == PositionKind.EXECUTION_SLOT) {
            var execution = session.map().executionPositions();
            for (int i = 0; i < execution.size(); i++) {
                if (execution.get(i) == region) return destinationId("execution/" + i, region);
            }
        }
        return null;
    }

    private UUID destinationId(String key, PositionRegion region) {
        return LegacySourceReader.destinationId(host.runtimeDefinition().id(), key, region);
    }

    public void request(ServerPlayer player, UUID id, long sequence, String hash, NavigationTransferAddress page) { delivery.request(player, id, sequence, hash, page); }
    public void forget(UUID player) {
        insideMeeting.remove(player);
        delivery.forget(player);
    }
}
