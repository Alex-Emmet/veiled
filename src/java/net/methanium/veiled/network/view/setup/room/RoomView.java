package net.methanium.veiled.network.view.setup.room;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface;

public record RoomView(UUID roomEpoch, long roomRevision, WaitingMode mode, RoomStage stage,
        PlayerSurface surface, SetupCapabilities capabilities, long configRevision,
        long editorContextRevision, long rosterRevision, long publicRulesRevision, List<RoomPlayerView> players,
        RoomStartStatus startStatus, UUID matchId, UUID resultMatchId, long waitingCycle, long selectionRevision,
        String joinCode, long preferenceRevision, Optional<LobbyStatusView> lobbyStatus, RoomRosterView roster,
        Optional<PrivateRoomView> privateRoom) {
    public RoomView(UUID roomEpoch, long roomRevision, WaitingMode mode, RoomStage stage, PlayerSurface surface,
            SetupCapabilities capabilities, long configRevision, long editorContextRevision, long rosterRevision,
            long publicRulesRevision, List<RoomPlayerView> players, RoomStartStatus startStatus,
            UUID matchId, UUID resultMatchId, long waitingCycle, long selectionRevision, String joinCode,
            long preferenceRevision, Optional<LobbyStatusView> lobbyStatus) {
        this(roomEpoch, roomRevision, mode, stage, surface, capabilities, configRevision, editorContextRevision,
            rosterRevision, publicRulesRevision, players, startStatus, matchId, resultMatchId, waitingCycle,
            selectionRevision, joinCode, preferenceRevision, lobbyStatus, RoomRosterView.summarize(roomRevision, players), Optional.empty());
    }

    public RoomView(UUID roomEpoch, long roomRevision, WaitingMode mode, RoomStage stage,
            PlayerSurface surface, SetupCapabilities capabilities, long configRevision, long editorContextRevision,
            long rosterRevision, long publicRulesRevision, List<RoomPlayerView> players, RoomStartStatus startStatus,
            UUID matchId, UUID resultMatchId, long waitingCycle, long selectionRevision) {
        this(roomEpoch, roomRevision, mode, stage, surface, capabilities, configRevision, editorContextRevision,
            rosterRevision, publicRulesRevision, players, startStatus, matchId, resultMatchId,
            waitingCycle, selectionRevision, null, 0, Optional.empty());
    }
    public RoomView {
        players = List.copyOf(players);
        Objects.requireNonNull(lobbyStatus);
        Objects.requireNonNull(roster);
        Objects.requireNonNull(privateRoom);
        if (players.size() > roster.size()) throw new IllegalArgumentException("Invalid first roster page");
        if (mode == WaitingMode.PRIVATE_ROOM && lobbyStatus.isPresent())
            throw new IllegalArgumentException("Private rooms have no public lobby lifecycle");
        lobbyStatus.flatMap(LobbyStatusView::administration).flatMap(LobbyAdminView::actionToken).ifPresent(token -> {
            if (!token.roomEpoch().equals(roomEpoch)) throw new IllegalArgumentException("Lobby action belongs to another room");
        });
    }
    public RoomView(UUID roomEpoch,long roomRevision,WaitingMode mode,RoomStage stage,PlayerSurface surface,SetupCapabilities capabilities,
            long configRevision,long editorContextRevision,long rosterRevision,long publicRulesRevision,List<RoomPlayerView> players,
            RoomStartStatus startStatus,UUID matchId,UUID resultMatchId) {
        this(roomEpoch,roomRevision,mode,stage,surface,capabilities,configRevision,editorContextRevision,rosterRevision,publicRulesRevision,
            players,startStatus,matchId,resultMatchId,0,0);
    }
    public ReadyToken readyToken() { return new ReadyToken(roomEpoch,waitingCycle,selectionRevision,publicRulesRevision,rosterRevision); }

    public RoomPlayerView player(UUID id) {
        return roster.own() != null && roster.own().playerId().equals(id) ? roster.own()
            : players.stream().filter(row -> row.playerId().equals(id)).findFirst().orElse(null);
    }
}
