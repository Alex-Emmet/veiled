package net.methanium.veiled.network.view.setup.room;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


import java.util.List;
import java.util.UUID;

public record RoomView(UUID roomEpoch, long roomRevision, WaitingMode mode, RoomStage stage,
        PlayerSurface surface, SetupCapabilities capabilities, long configRevision,
        long editorContextRevision, long rosterRevision, long publicRulesRevision, List<RoomPlayerView> players,
        RoomStartStatus startStatus, UUID matchId, UUID resultMatchId, long waitingCycle, long selectionRevision,
        String joinCode, long preferenceRevision, String lobbyStatusKey) {
    public RoomView(UUID roomEpoch, long roomRevision, WaitingMode mode, RoomStage stage, PlayerSurface surface,
            SetupCapabilities capabilities, long configRevision, long editorContextRevision, long rosterRevision,
            long publicRulesRevision, List<RoomPlayerView> players, RoomStartStatus startStatus,
            UUID matchId, UUID resultMatchId, long waitingCycle, long selectionRevision, String joinCode) {
        this(roomEpoch, roomRevision, mode, stage, surface, capabilities, configRevision, editorContextRevision,
            rosterRevision, publicRulesRevision, players, startStatus, matchId, resultMatchId, waitingCycle,
            selectionRevision, joinCode, 0, null);
    }
    public RoomView(UUID roomEpoch, long roomRevision, WaitingMode mode, RoomStage stage,
            PlayerSurface surface, SetupCapabilities capabilities, long configRevision, long editorContextRevision,
            long rosterRevision, long publicRulesRevision, List<RoomPlayerView> players, RoomStartStatus startStatus,
            UUID matchId, UUID resultMatchId, long waitingCycle, long selectionRevision) {
        this(roomEpoch, roomRevision, mode, stage, surface, capabilities, configRevision, editorContextRevision,
            rosterRevision, publicRulesRevision, players, startStatus, matchId, resultMatchId, waitingCycle, selectionRevision, null);
    }
    public RoomView { players = List.copyOf(players); }
    public RoomView(UUID roomEpoch,long roomRevision,WaitingMode mode,RoomStage stage,PlayerSurface surface,SetupCapabilities capabilities,
            long configRevision,long editorContextRevision,long rosterRevision,long publicRulesRevision,List<RoomPlayerView> players,
            RoomStartStatus startStatus,UUID matchId,UUID resultMatchId) {
        this(roomEpoch,roomRevision,mode,stage,surface,capabilities,configRevision,editorContextRevision,rosterRevision,publicRulesRevision,
            players,startStatus,matchId,resultMatchId,0,0);
    }
    public ReadyToken readyToken() { return new ReadyToken(roomEpoch,waitingCycle,selectionRevision,publicRulesRevision,rosterRevision); }
}
