package net.methanium.veiled.server.match;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.position.PositionAssignment;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationGuidancePolicy;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceAddress;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.spatial.PlayerSpatialContexts;
import net.methanium.veiled.server.spatial.SpatialNavigationDelivery;
import net.minecraft.server.level.ServerPlayer;

public final class MatchNavigation {
    private final MinecraftMatchHost host;
    private final GameSession session;
    private final NavigationTransferData data;
    private final SpatialNavigationDelivery delivery;
    private final Map<UUID, PositionTarget> insideMeeting = new HashMap<>();
    public MatchNavigation(MinecraftMatchHost host, GameSession session, NavigationTransferData data) {
        this.host = host; this.session = session; this.data = data;
        var server = host.runtimeLevel().getServer();
        delivery = new SpatialNavigationDelivery(server, ServerRuntime.get(server).spatialContexts(), host.spatialContext(), data);
    }
    public void tick() {
        var players = session.players().stream().map(participant -> host.player(participant.id()))
            .filter(Objects::nonNull).filter(player -> player.level() == host.runtimeLevel()).toList();
        delivery.tick(players, this::preloads);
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
                localOnly ? destination : meeting.target(), localOnly, localOnly ? null : meetingId(meeting));
        }
    }

    /** The meeting area first, then the player's own house, then the execution slots, which leave little time for a download. */
    private List<Integer> preloads(ServerPlayer player) {
        var maps = new ArrayList<Integer>();
        var meeting = host.runtimeDefinition().meetingArea();
        if (meeting != null) maps.add(data.table().findExact(meetingId(meeting), DestinationKey.of(meeting)));
        var participant = session.findPlayer(player.getUUID());
        var house = participant == null ? null : session.slot(participant).house();
        if (house != null) maps.add(data.table().findExact(homeId(participant, house), DestinationKey.of(house)));
        var executions = session.map().executionPositions();
        for (int index = 0; index < session.meeting().executionSlotCount(); index++)
            maps.add(data.table().findExact(executionId(index, executions.get(index)), DestinationKey.of(executions.get(index))));
        return maps.stream().filter(map -> map >= 0).distinct().toList();
    }

    private void clearGuidance(PlayerSpatialContexts contexts, ServerPlayer player) {
        insideMeeting.remove(player.getUUID());
        contexts.guidance(player, "", null);
    }

    private UUID assignmentId(PositionAssignment assignment, UUID player) {
        var region = assignment.target();
        if (region.objectId() != null) return region.objectId();

        if (assignment.kind() == PositionKind.MEETING_AREA) {
            return meetingId(region);
        }
        if (assignment.kind() == PositionKind.HOUSE) {
            return homeId(session.player(player), region);
        }
        if (assignment.kind() == PositionKind.EXECUTION_SLOT) {
            var execution = session.map().executionPositions();
            for (int i = 0; i < execution.size(); i++) {
                if (execution.get(i) == region) return executionId(i, region);
            }
        }
        return null;
    }

    private UUID meetingId(PositionRegion region) {
        return region.objectId() != null ? region.objectId() : destinationId("meeting-area", region);
    }

    private UUID homeId(GamePlayer player, PositionRegion region) {
        return region.objectId() != null ? region.objectId() : destinationId("home/" + player.seatIndex(), region);
    }

    private UUID executionId(int index, PositionRegion region) {
        return region.objectId() != null ? region.objectId() : destinationId("execution/" + index, region);
    }

    private UUID destinationId(String key, PositionRegion region) {
        return LegacySourceReader.destinationId(host.runtimeDefinition().id(), key, region);
    }

    public void request(ServerPlayer player, NavigationPieceAddress address) { delivery.request(player, address); }
    public void forget(UUID player) {
        insideMeeting.remove(player);
        delivery.forget(player);
    }
}
