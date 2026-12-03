package net.methanium.veiled.network;

import static net.methanium.veiled.network.PayloadCodecAssertions.assertRoundTrip;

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
import net.methanium.veiled.item.LanternObservation;
import net.methanium.veiled.network.payload.match.StartMatchPayload;
import net.methanium.veiled.network.payload.match.MatchClientLoadingPayload;
import net.methanium.veiled.network.payload.match.MatchClientReadyPayload;
import net.methanium.veiled.network.payload.match.MatchPortalLoadingPayload;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Bounds;
import net.methanium.veiled.spatial.portal.PortalProjectionKey;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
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
import net.minecraft.world.InteractionHand;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RoomReadinessPayloadTest {
    private static final Identifier MATCH_DIMENSION = Identifier.parse("veiled:runtime/match");

    @Test void lanternExposurePreservesContextAndSeparatesEligibilityFromProxyInstallation() {
        UUID match = UUID.randomUUID(), context = UUID.randomUUID();
        var eligible = new LocalLanternProxyPayload.Exposure(UUID.randomUUID(), 3, InteractionHand.MAIN_HAND, null, false);
        var proxied = new LocalLanternProxyPayload.Exposure(UUID.randomUUID(), 4, InteractionHand.OFF_HAND, new BlockPos(7, 70, 9), true);
        assertRoundTrip(LocalLanternProxyPayload.CODEC,
            new LocalLanternProxyPayload(match, context, 12, MATCH_DIMENSION, 15, 42, List.of(eligible, proxied)));
        assertRoundTrip(LocalLanternProxyPayload.CODEC,
            new LocalLanternProxyPayload(match, context, 12, MATCH_DIMENSION, 16, 42, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new LocalLanternProxyPayload(match, context, 12,
            MATCH_DIMENSION, 15, 42, List.of(eligible, eligible)));
    }

    @Test void lanternEmitterSnapshotPreservesMixedReceiptsAndRequiresCompleteGroups() {
        UUID match = UUID.randomUUID(), context = UUID.randomUUID();
        var held = new LanternEmitterPayload.Emitter(UUID.randomUUID(), 2,
            new LanternEmitterPayload.Anchor(UUID.randomUUID(), 42, InteractionHand.OFF_HAND),
            new LanternEmitterPayload.SelfItem(UUID.randomUUID(), 7), LanternEmitterPayload.LANTERN);
        var ground = new LanternEmitterPayload.Emitter(UUID.randomUUID(), 3,
            new LanternEmitterPayload.Anchor(UUID.randomUUID(), 43, null),
            new LanternEmitterPayload.ObservedItem(new LanternObservation(UUID.randomUUID(), 3)), LanternEmitterPayload.LANTERN);
        var proxy = new BlockPos(7, 70, 9);
        var group = new LanternEmitterPayload.Group(UUID.randomUUID(), 8, proxy, List.of(held.handle(), ground.handle()));

        assertRoundTrip(LanternEmitterPayload.CODEC,
            new LanternEmitterPayload(match, context, 12, MATCH_DIMENSION, 15, List.of(held, ground), List.of(group)));
        assertRoundTrip(LanternEmitterPayload.CODEC,
            new LanternEmitterPayload(match, context, 12, MATCH_DIMENSION, 16, List.of(), List.of()));

        assertThrows(IllegalArgumentException.class, () -> new LanternEmitterPayload(match, context, 12, MATCH_DIMENSION,
            16, List.of(held), List.of(group)));
        assertThrows(IllegalArgumentException.class, () -> new LanternEmitterPayload(match, context, 12, MATCH_DIMENSION,
            16, List.of(held, held), List.of()));
        var duplicateMember = new LanternEmitterPayload.Group(group.handle(), 8, proxy, List.of(held.handle(), held.handle()));
        assertThrows(IllegalArgumentException.class, () -> new LanternEmitterPayload(match, context, 12, MATCH_DIMENSION,
            16, List.of(held, ground), List.of(duplicateMember)));
    }

    @Test void portalLoadingPreservesExactDependenciesAndBoundsRequiredCoverage() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        UUID match = UUID.randomUUID(), context = UUID.randomUUID(), request = UUID.randomUUID();
        var loading = new MatchClientLoadingPayload(match, "minecraft:overworld", 2, 3, 4, context, 5, 6);
        var header = new PortalProjectionHeader(1, new PortalProjectionKey(match, new SpatialContextId(context), 5, 7, 8, 9),
            Identifier.parse(loading.dimension()), new Bounds(new Address(0, 0, 0), new Address(128, 0, 0)),
            "0".repeat(64), "1".repeat(64), "2".repeat(64), MatchPhase.NIGHT_SELECTION, true, false);
        var required = java.util.stream.IntStream.range(0, 128).mapToObj(x -> new Address(x, 0, 0)).toList();
        try {
            var payload = new MatchPortalLoadingPayload(loading, request, header, required);
            MatchPortalLoadingPayload.CODEC.encode(buffer, payload);
            assertEquals(payload, MatchPortalLoadingPayload.CODEC.decode(buffer));
            assertFalse(buffer.isReadable());

            var usable = new MatchClientReadyPayload.PortalUsability(request, header.key());
            var receipt = new MatchClientReadyPayload(match, loading.token(), usable);
            MatchClientReadyPayload.CODEC.encode(buffer, receipt);
            assertEquals(receipt, MatchClientReadyPayload.CODEC.decode(buffer));
            assertThrows(IllegalArgumentException.class, () -> new MatchClientReadyPayload(UUID.randomUUID(), loading.token(), usable));

            var empty = new MatchPortalLoadingPayload(loading, request, header, List.of());
            MatchPortalLoadingPayload.CODEC.encode(buffer, empty);
            assertEquals(empty, MatchPortalLoadingPayload.CODEC.decode(buffer));
            assertFalse(buffer.isReadable());

            var mismatches = List.of(
                new MatchClientLoadingPayload(UUID.randomUUID(), loading.dimension(), 2, 3, 4, context, 5, 6),
                new MatchClientLoadingPayload(match, "minecraft:the_nether", 2, 3, 4, context, 5, 6),
                new MatchClientLoadingPayload(match, loading.dimension(), 2, 3, 4, UUID.randomUUID(), 5, 6),
                new MatchClientLoadingPayload(match, loading.dimension(), 2, 3, 4, context, 10, 6));
            for (var mismatch : mismatches)
                assertThrows(IllegalArgumentException.class, () -> new MatchPortalLoadingPayload(mismatch, request, header, required));
            assertThrows(IllegalArgumentException.class, () -> new MatchPortalLoadingPayload(loading, request, header,
                List.of(new Address(-1, 0, 0))));
            assertThrows(IllegalArgumentException.class, () -> new MatchPortalLoadingPayload(loading, request, header,
                List.of(new Address(0, 0, 0), new Address(0, 0, 0))));
            var oversized = java.util.stream.IntStream.range(0, 129).mapToObj(x -> new Address(x, 0, 0)).toList();
            assertThrows(IllegalArgumentException.class, () -> new MatchPortalLoadingPayload(loading, request, header, oversized));

            MatchClientLoadingPayload.CODEC.encode(buffer, loading);
            buffer.writeUUID(request);
            PortalProjectionWire.writeHeader(buffer, header);
            buffer.writeVarInt(129);
            assertThrows(IllegalArgumentException.class, () -> MatchPortalLoadingPayload.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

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

    @Test void startReviewPreservesTheReviewedRosterProjection() {
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            UUID epoch=UUID.randomUUID();
            var request=new StartMatchPayload(epoch,UUID.randomUUID(),22,23,new ReadyToken(epoch,24,25,26,27),28);
            StartMatchPayload.CODEC.encode(buffer,request);
            assertEquals(request,StartMatchPayload.CODEC.decode(buffer));
            assertFalse(buffer.isReadable());
        } finally { buffer.release(); }
    }

    @Test void reviewEncodingRequiresARoomContextForTheRosterRevision() {
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            buffer.writeUUID(UUID.randomUUID()); buffer.writeUUID(UUID.randomUUID()); buffer.writeVarLong(0); buffer.writeVarLong(0); buffer.writeBoolean(false);
            buffer.writeVarLong(1);
            assertThrows(IllegalArgumentException.class,() -> StartMatchPayload.CODEC.decode(buffer));
        } finally { buffer.release(); }
    }
}
