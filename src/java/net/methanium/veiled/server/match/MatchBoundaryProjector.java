package net.methanium.veiled.server.match;

import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashSet;
import net.methanium.veiled.server.lobby.LobbyDestinationProvider;
import net.methanium.veiled.server.audience.MatchAudienceService;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.server.spatial.PlayerMovementPlan;
import net.methanium.veiled.server.spatial.PlayerSceneTransitionService;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.methanium.veiled.spatial.SpatialContextView;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.position.PositionState;
import net.methanium.veiled.position.boundary.BoundarySnapshot;
import net.methanium.veiled.server.spatial.SpatialBoundaryService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

// Projects the pending or active match's boundary policy and owns the meeting envelope latch.
public final class MatchBoundaryProjector implements SpatialBoundaryService.Projector {
    private final MinecraftServer server;
    private final Supplier<GameSession> sessions;
    private final LobbyDestinationProvider lobby;
    private final PlayerSceneTransitionService scenes;
    private final MatchAudienceService observers;
    private final EditorRuntimeRegistry editors;
    // Latched on full-body entry and kept until the meeting ends; travel into the meeting stays unconfined.
    private final Set<UUID> meetingLatched = new HashSet<>();
    private GameSession latchSession;

    public MatchBoundaryProjector(MinecraftServer server, Supplier<GameSession> sessions, LobbyDestinationProvider lobby,
            PlayerSceneTransitionService scenes, MatchAudienceService observers, EditorRuntimeRegistry editors) {
        this.server = server;
        this.sessions = sessions;
        this.lobby = lobby;
        this.scenes = scenes;
        this.observers = observers;
        this.editors = editors;
    }

    @Override
    public SpatialBoundaryService.Projection project(ServerPlayer player, Optional<PositionState> override) {
        var editor = editors.get(player.getUUID());
        if (editor != null && editor.level() == player.level()) {
            var map = editor.definition();
            var context = new SpatialContextView(new SpatialContextId(editors.workspaceId(editor)), SpatialContextKind.EDITOR,
                editor.level().dimension().identifier().toString(), map.id(), map.revision(), map.artifactRevision());
            return new SpatialBoundaryService.Projection(context, editor.level(), PlayerMovementPlan.UNRESTRICTED);
        }
        var session = sessions.get();
        if (session == null || !(session.host() instanceof MinecraftMatchHost host)
                || player.level() != host.runtimeLevel() && override.isEmpty())
            return lobbyProjection(player);
        var map = host.runtimeDefinition();
        if (observers.find(player.getUUID()).filter(entry -> entry.matchId().equals(session.matchId())).isPresent()) {
            var plan = map.playArea() == null ? PlayerMovementPlan.UNRESTRICTED
                : new PlayerMovementPlan(new BoundarySnapshot(List.of(PlayerMovementPlan.mapVolume(map)), map.boundaryContract()), null, 0);
            return new SpatialBoundaryService.Projection(host.spatialContext(), host.runtimeLevel(), plan, null, host.mapBoundary());
        }
        if (session.findPlayer(player.getUUID()) == null)
            return lobbyProjection(player);
        if (session != latchSession || session.phase() != MatchPhase.MEETING) {
            meetingLatched.clear();
            latchSession = session;
        }
        UUID id = player.getUUID();
        if (session.phase() == MatchPhase.MEETING && map.meetingArea() != null && player.level() == host.runtimeLevel()
                && MatchBoundaryPolicy.insideHorizontal(map.meetingArea().horizontalRegion(), player.getBoundingBox(), map.boundaryContract()))
            meetingLatched.add(id);
        var state = override.orElseGet(() -> session.positionController().state(id));
        var plan = MatchBoundaryPolicy.plan(session.phase(), map, state, meetingLatched.contains(id),
            MatchBoundaryPolicy.halfWidth(player.getBoundingBox()));
        var room = plan.legacyRoom() == null ? null
            : new net.methanium.veiled.infrastructure.acoustic.geometry.PublishedRoomCollision(host.acoustics().topology(), plan.legacyRoom());
        return new SpatialBoundaryService.Projection(host.spatialContext(), host.runtimeLevel(), plan, room, host.mapBoundary());
    }

    private SpatialBoundaryService.Projection lobbyProjection(ServerPlayer player) {
        var ready = lobby.readyLobby().map(runtime -> runtime.boundary(player)).orElse(null);
        return ready == null ? scenes.recoveryBoundary(player) : ready;
    }

    @Override
    public void acceptedMovement(ServerPlayer player) {
        var session = sessions.get();
        if (session != null && session.findPlayer(player.getUUID()) != null) session.positionController().acceptedMovement(player.getUUID());
    }

    @Override
    public List<ServerPlayer> governed() {
        var session = sessions.get();
        var players = new LinkedHashSet<ServerPlayer>();
        if (session != null) session.players().stream().map(participant -> server.getPlayerList().getPlayer(participant.id()))
            .filter(Objects::nonNull).forEach(players::add);
        for (var entry : observers.entries()) {
            var player = server.getPlayerList().getPlayer(entry.playerId());
            if (player != null) players.add(player);
        }
        for (var id : editors.snapshot().keySet()) {
            var player = server.getPlayerList().getPlayer(id);
            if (player != null) players.add(player);
        }
        lobby.readyLobby().ifPresent(runtime -> players.addAll(runtime.occupants()));
        players.addAll(scenes.recoveryOccupants());
        return List.copyOf(players);
    }
}
