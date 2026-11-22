package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.network.codec.setup.LobbyStatusViewCodec;
import net.methanium.veiled.network.payload.setup.room.LobbyActionPayload;
import net.methanium.veiled.network.payload.setup.room.LobbyActionResultPayload;
import net.methanium.veiled.network.payload.setup.room.RoomViewPayload;
import net.methanium.veiled.network.payload.spatial.SpatialContextPayload;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.methanium.veiled.spatial.SpatialContextUpdate;
import net.methanium.veiled.spatial.SpatialContextView;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

final class LobbyStatusPayloadTest {
    private final RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);

    @AfterEach void releaseBuffer() { buffer.release(); }

    @Test void roomStatusAndActionRoundTripWithoutChangingReadyToken() {
        UUID roomEpoch = UUID.randomUUID();
        var token = new LobbyActionToken(roomEpoch, UUID.randomUUID(), 7, 12);
        var incident = new LobbyDiagnosticView(LobbyDiagnosticView.Reason.FINALIZATION, Optional.of(UUID.randomUUID()));
        var action = LobbyAdminAction.RECONCILE_FINALIZATION;
        var admin = new LobbyAdminView(new LobbyAdminView.NextRestart(true, Optional.of("future"), 500,
            LobbyAdminView.SelectionAvailability.OFFLINE_DECOMMISSION_REQUIRED, Optional.empty(), 3), 7, Optional.of("current"), Optional.of("current"),
            Optional.of("older"), LobbyAdminView.Stability.CHECKPOINTED, true,
            LobbyAdminView.PreparationStep.NONE, LobbyAdminView.Finalization.RETRY_WAIT, Optional.empty(),
            Optional.of(incident), Optional.of(token), Set.of(action));
        var status = new LobbyStatusView(LobbyStatusView.Destination.PUBLIC_LOBBY, LobbyStatusView.Lifecycle.READY,
            7, LobbyStatusView.TutorialAdmission.INVALID_CHECKPOINT, Optional.of(admin));
        var room = new RoomView(roomEpoch, 3, WaitingMode.PUBLIC_LOBBY, RoomStage.WAITING, PlayerSurface.PUBLIC_LOBBY,
            new SetupCapabilities(true, true, false, false), 4, 5, 6, 8, List.of(),
            new RoomStartStatus(false, List.of(), 0), null, null, 13, 14, null, 0, Optional.of(status));

        var decoded = roundTrip(RoomViewPayload.CODEC, new RoomViewPayload(room)).view();
        assertEquals(room, decoded);
        assertEquals(new ReadyToken(roomEpoch, 13, 14, 8, 6), decoded.readyToken());

        var request = new LobbyActionPayload(UUID.randomUUID(), token, action);
        assertEquals(request, roundTrip(LobbyActionPayload.CODEC, request));
        var result = new LobbyActionResultPayload(request.operationId(), roomEpoch, LobbyActionResultPayload.Status.ACCEPTED);
        assertEquals(result, roundTrip(LobbyActionResultPayload.CODEC, result));
    }

    @Test void unknownDestinationIsRejected() {
        buffer.writeByte(255);
        assertThrows(DecoderException.class, () -> LobbyStatusViewCodec.read(buffer));
    }

    @Test void negativeRevisionIsRejected() {
        statusHeader(1, -1, false);
        assertThrows(IllegalArgumentException.class, () -> LobbyStatusViewCodec.read(buffer));
    }

    @Test void fallbackCannotHaveReadyLifecycle() {
        statusHeader(0, 0, false);
        assertThrows(IllegalArgumentException.class, () -> LobbyStatusViewCodec.read(buffer));
    }

    @Test void oversizedReleaseIdIsRejected() {
        statusHeader(1, 0, true);
        buffer.writeBoolean(true).writeBoolean(true);
        buffer.writeUtf("r".repeat(LobbyAdminView.MAX_RELEASE_ID + 1));
        assertThrows(DecoderException.class, () -> LobbyStatusViewCodec.read(buffer));
    }

    @Test void duplicateActionsAreRejected() {
        statusHeader(1, 0, true);
        buffer.writeBoolean(false).writeBoolean(false).writeVarLong(30_000).writeByte(0).writeBoolean(false);
        buffer.writeVarLong(0).writeVarLong(0);
        buffer.writeBoolean(false).writeBoolean(false).writeBoolean(false);
        buffer.writeByte(0).writeBoolean(false);
        buffer.writeByte(0).writeByte(0).writeBoolean(false).writeBoolean(false).writeBoolean(false);
        buffer.writeByte(2).writeByte(1).writeByte(1);
        assertThrows(DecoderException.class, () -> LobbyStatusViewCodec.read(buffer));
    }

    @Test void browserInspectionRoundTripsAnExactIdentityAndCheckedHost() {
        var epoch = UUID.randomUUID();
        var request = UUID.randomUUID();
        var identity = new net.methanium.veiled.network.view.setup.room.LobbyReleasePage.Identity("future", "f".repeat(64));
        var action = new net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserRequest(epoch, request,
            net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserRequest.Action.INSPECT, 1, 3, 2,
            Optional.of(identity), 0, Optional.empty());
        assertEquals(action, roundTrip(net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserRequest.CODEC, action));
        var row = new net.methanium.veiled.network.view.setup.room.LobbyReleasePage.Row(Optional.of(identity), "default",
            5, 4, false, false, false, false, true, true, Optional.empty());
        var page = new net.methanium.veiled.network.view.setup.room.LobbyReleasePage(3, 1, 1, true, List.of(row), Optional.empty());
        var host = new net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserResult.CheckedHost(
            "26.3", "primary-v1", "minecraft:overworld", -64, 384);
        var result = new net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserResult(epoch, request,
            net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserResult.Status.VERIFIED_COMPATIBLE,
            Optional.of(page), Optional.empty(), Optional.of(host));
        assertEquals(result, roundTrip(net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserResult.CODEC, result));
    }

    @Test void recoveryContextHasItsOwnWireKind() {
        var view = new SpatialContextView(SpatialContextId.create(), SpatialContextKind.LOBBY_RECOVERY,
            "minecraft:overworld", "recovery", 2, 1);
        var payload = new SpatialContextPayload(new SpatialContextUpdate(3, Optional.of(view)));
        assertEquals(payload, roundTrip(SpatialContextPayload.CODEC, payload));
    }

    private void statusHeader(int destination, long generation, boolean administration) {
        buffer.writeByte(destination).writeByte(2);
        buffer.writeVarLong(generation).writeByte(0).writeBoolean(administration);
    }

    private <T> T roundTrip(StreamCodec<RegistryFriendlyByteBuf, T> codec, T value) {
        codec.encode(buffer, value);
        T decoded = codec.decode(buffer);
        assertFalse(buffer.isReadable());
        buffer.clear();
        return decoded;
    }
}
