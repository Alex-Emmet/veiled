package net.methanium.veiled.network.view;

import java.util.List;
import java.util.UUID;

public record RoomView(UUID roomEpoch, long roomRevision, WaitingMode mode, RoomStage stage,
        PlayerSurface surface, SetupCapabilities capabilities, long configRevision,
        long editorContextRevision, long rosterRevision, long publicRulesRevision, List<RoomPlayerView> players,
        RoomStartStatus startStatus, UUID matchId, UUID resultMatchId, long waitingCycle, long selectionRevision) {
    public RoomView { players = List.copyOf(players); }
    public RoomView(UUID roomEpoch,long roomRevision,WaitingMode mode,RoomStage stage,PlayerSurface surface,SetupCapabilities capabilities,
            long configRevision,long editorContextRevision,long rosterRevision,long publicRulesRevision,List<RoomPlayerView> players,
            RoomStartStatus startStatus,UUID matchId,UUID resultMatchId) {
        this(roomEpoch,roomRevision,mode,stage,surface,capabilities,configRevision,editorContextRevision,rosterRevision,publicRulesRevision,
            players,startStatus,matchId,resultMatchId,0,0);
    }
    public ReadyToken readyToken() { return new ReadyToken(roomEpoch,waitingCycle,selectionRevision,publicRulesRevision,rosterRevision); }
}
