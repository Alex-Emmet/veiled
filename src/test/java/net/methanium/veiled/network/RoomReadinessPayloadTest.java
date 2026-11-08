package net.methanium.veiled.network;

import io.netty.buffer.Unpooled;
import java.util.*;
import net.methanium.veiled.network.payload.match.StartMatchPayload;
import net.methanium.veiled.network.payload.setup.*;
import net.methanium.veiled.network.view.*;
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
                new SetupCapabilities(true,true,true,true),11,12,13,14,List.of(),new RoomStartStatus(false,List.of("map.selection.missing")),null,null,15,16);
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
