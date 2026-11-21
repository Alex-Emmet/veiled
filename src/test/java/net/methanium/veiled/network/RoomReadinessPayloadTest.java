package net.methanium.veiled.network;

import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import io.netty.buffer.Unpooled;
import java.util.*;
import net.methanium.veiled.network.payload.match.StartMatchPayload;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RoomReadinessPayloadTest {
    @Test void readinessExchangePreservesOperationAndEveryRevisionDomain() {
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            var token=new ReadyToken(UUID.randomUUID(),2,3,4,5);
            var request=new SetRoomReadyPayload(UUID.randomUUID(),token,true);
            SetRoomReadyPayload.CODEC.encode(buffer,request);
            assertEquals(request,SetRoomReadyPayload.CODEC.decode(buffer));
            assertFalse(buffer.isReadable());
            var result=new RoomReadyResultPayload(request.operationId(),new ReadyToken(token.roomEpoch(),3,3,4,5),RoomReadyResultPayload.Status.CONTEXT_CHANGED,false);
            RoomReadyResultPayload.CODEC.encode(buffer,result);
            assertEquals(result,RoomReadyResultPayload.CODEC.decode(buffer));
            assertFalse(buffer.isReadable());
        } finally { buffer.release(); }
    }

    @Test void roomSnapshotPreservesCycleAndExactSelectionRevision() {
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            var room=new RoomView(UUID.randomUUID(),10,WaitingMode.PRIVATE_ROOM,RoomStage.WAITING,PlayerSurface.PRIVATE_ROOM,
                new SetupCapabilities(true,true,true,true),11,12,13,14,
                List.of(new net.methanium.veiled.network.view.setup.room.RoomPlayerView(UUID.randomUUID(), "Player",
                    net.methanium.veiled.connection.JoinState.UNDECIDED, true, true,
                    net.methanium.veiled.network.view.setup.room.LobbyPresence.PRIVATE_WAITING,
                    net.methanium.veiled.network.view.setup.room.ReadyState.NOT_READY, true)),
                new RoomStartStatus(false, List.of(new net.methanium.veiled.network.view.setup.room.MatchSetupIssueView(
                    net.methanium.veiled.map.validation.IssueSeverity.ERROR, "map.selection.missing", "mapId",
                    net.methanium.veiled.network.view.setup.room.SetupIssueDestination.MAP_SELECTION, List.of()))),
                null,null,15,16);
            RoomViewPayload.CODEC.encode(buffer,new RoomViewPayload(room));
            var decoded=RoomViewPayload.CODEC.decode(buffer).view();
            assertEquals(room,decoded);
            assertEquals(new ReadyToken(room.roomEpoch(),15,16,14,13),decoded.readyToken());
            assertFalse(buffer.isReadable());
        } finally { buffer.release(); }
    }

    @Test void startReviewPreservesSeparateOnlineAndOfflineAcknowledgements() {
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            UUID epoch=UUID.randomUUID();
            var request=new StartMatchPayload(epoch,UUID.randomUUID(),22,23,new ReadyToken(epoch,24,25,26,27),Set.of(UUID.randomUUID()),Set.of(UUID.randomUUID()));
            StartMatchPayload.CODEC.encode(buffer,request);
            assertEquals(request,StartMatchPayload.CODEC.decode(buffer));
            assertFalse(buffer.isReadable());
        } finally { buffer.release(); }
    }

    @Test void contradictoryReviewEncodingRejectsDuplicateAccounts() {
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            buffer.writeUUID(UUID.randomUUID()); buffer.writeUUID(UUID.randomUUID()); buffer.writeVarLong(0); buffer.writeVarLong(0); buffer.writeBoolean(false);
            UUID player=UUID.randomUUID(); buffer.writeVarInt(2); buffer.writeUUID(player); buffer.writeUUID(player);
            assertThrows(IllegalArgumentException.class,() -> StartMatchPayload.CODEC.decode(buffer));
        } finally { buffer.release(); }
    }
}
