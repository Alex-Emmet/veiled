package net.methanium.veiled.network.view;

import java.util.List;
import java.util.UUID;

public record RoomView(UUID roomEpoch, long roomRevision, WaitingMode mode, RoomStage stage,
        PlayerSurface surface, SetupCapabilities capabilities, long configRevision,
        long editorContextRevision, long rosterRevision, long publicRulesRevision, List<RoomPlayerView> players,
        RoomStartStatus startStatus, UUID matchId, UUID resultMatchId) {
    public RoomView { players = List.copyOf(players); }
}
