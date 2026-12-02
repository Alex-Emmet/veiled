package net.methanium.veiled.network.receiver.spatial;

import com.mojang.authlib.GameProfile;
import io.netty.util.ReferenceCountUtil;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.fixtures.LobbyTestConnection;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess;
import net.methanium.veiled.network.payload.spatial.GuidancePayload;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialActionPayload;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialActionPayload.Action;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialStatusPayload.Status;
import net.methanium.veiled.network.payload.spatial.SelectLobbyDestinationPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.connection.network.AdmissionDecision;
import net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime.Traffic;
import net.methanium.veiled.server.spatial.PlayerSpatialContexts;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.methanium.veiled.spatial.SpatialContextView;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerPlayer;

public final class LobbyRequestGameTests {
    @GameTest
    public void registeredLobbyPacketsShareFeedbackAndKeepMutationCreditsSeparate(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var manager = ServerRuntime.get(server);
        var network = manager.participantNetwork();
        var destination = new SelectLobbyDestinationPayload(UUID.randomUUID(), 1, 1, "invalid");
        try (var connection = LobbyTestConnection.join(server, new GameProfile(UUID.randomUUID(), "LobbyReadFlood"))) {
            var player = connection.player();
            outgoing(connection, ClientboundSystemChatPacket.class);
            for (int i = 0; i < 20; i++) send(player, destination);

            var feedback = outgoing(connection, ClientboundSystemChatPacket.class);
            helper.assertTrue(feedback.size() == 1 && translated(feedback.getFirst(), "message.veiled.lobby.destination_stale"),
                "Only the first stale destination may use the shared feedback opportunity");
            helper.assertTrue(network.tryAdmit(server, player, Traffic.READ) instanceof AdmissionDecision.Deferred,
                "Destination traffic must exhaust its connection's read credits");
        }

        try (var connection = LobbyTestConnection.join(server, new GameProfile(UUID.randomUUID(), "LobbyReplayFlood"))) {
            var player = connection.player();
            outgoing(connection, ClientboundSystemChatPacket.class);
            var context = SpatialContextId.create();
            var attached = manager.spatialContexts().attach(player, new SpatialContextView(context,
                SpatialContextKind.PUBLIC_LOBBY, "minecraft:overworld", "lobby-replay", 1, 1));
            try {
                var replay = new LobbyTutorialActionPayload(context.value(), attached.contextSequence(), Action.REPLAY);
                for (int i = 0; i < 20; i++) send(player, replay);
                send(player, destination);
            } finally {
                manager.spatialContexts().disconnect(player);
            }

            var feedback = outgoing(connection, ClientboundSystemChatPacket.class);
            helper.assertTrue(feedback.size() == 1 && translated(feedback.getFirst(), "veiled.tutorial.unavailable"),
                "A rejected replay must reuse its reserved feedback opportunity");
            helper.assertTrue(network.tryAdmit(server, player, Traffic.READ) instanceof AdmissionDecision.Deferred,
                "Tutorial replay traffic must use read credits");
            helper.assertTrue(network.tryAdmit(server, player, Traffic.PRIVATE) instanceof AdmissionDecision.Admitted,
                "Tutorial replay traffic must leave mutation credits available");

            connection.channel().close().syncUninterruptibly();
            helper.assertTrue(network.tryAdmit(server, player, Traffic.PRIVATE) instanceof AdmissionDecision.ObsoleteConnection,
                "A closed connection must lose admission before its disconnect callback");
        }
        helper.succeed();
    }

    @GameTest
    public void deferredLobbyPacketsPublishOneBusyMessage(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var network = ServerRuntime.get(server).participantNetwork();
        try (var connection = LobbyTestConnection.join(server, new GameProfile(UUID.randomUUID(), "LobbyBusy"))) {
            var player = connection.player();
            outgoing(connection, ClientboundSystemChatPacket.class);
            for (int i = 0; i < 20; i++) network.tryAdmit(server, player, Traffic.READ);

            var destination = new SelectLobbyDestinationPayload(UUID.randomUUID(), 1, 1, "invalid");
            var replay = new LobbyTutorialActionPayload(UUID.randomUUID(), 1, Action.REPLAY);
            for (int i = 0; i < 20; i++) {
                send(player, destination);
                send(player, replay);
            }

            var feedback = outgoing(connection, ClientboundSystemChatPacket.class);
            helper.assertTrue(feedback.size() == 1 && translated(feedback.getFirst(), "message.veiled.lobby.request_busy"),
                "Deferred destination and tutorial replay packets must share one busy message");
        }
        helper.succeed();
    }

    @GameTest
    public void guidancePublishesOnlyTheLatestDistinctSelection(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        try (var connection = LobbyTestConnection.join(server, new GameProfile(UUID.randomUUID(), "LobbyGuidance"))) {
            var player = connection.player();
            var contexts = new PlayerSpatialContexts();
            var context = SpatialContextId.create();
            var attached = contexts.attach(player, new SpatialContextView(context, SpatialContextKind.PUBLIC_LOBBY,
                "minecraft:overworld", "lobby-guidance", 1, 1));
            var destination = new PositionRegion(0.5, 80, 0.5, 0, 0, 1).target();
            var first = contexts.guidance(player, "first", destination);
            for (int i = 0; i < 20; i++) {
                helper.assertTrue(contexts.guidance(player, "first", destination) == first,
                    "Identical selections must preserve their target revision");
            }
            contexts.guidance(player, "intermediate", destination);
            var last = contexts.guidance(player, "last", destination);
            helper.assertTrue(last.targetRevision() == first.targetRevision() + 2,
                "Only distinct selections should advance the target revision");
            contexts.publish(server);
            contexts.publish(server);

            var payloads = outgoing(connection, ClientboundCustomPayloadPacket.class).stream()
                .map(ClientboundCustomPayloadPacket::payload).filter(GuidancePayload.class::isInstance)
                .map(GuidancePayload.class::cast).toList();
            helper.assertTrue(payloads.size() == 1, "Dirty guidance must coalesce to one publication");
            var update = payloads.getFirst().update();
            helper.assertTrue(update.contextSequence() == attached.contextSequence()
                && update.target().orElseThrow().equals(last), "The payload must contain the last admitted target");
        }
        helper.succeed();
    }

    public static void obsoleteScopeCannotMutateInstalledLobby(ServerPlayer player) {
        var server = player.level().getServer();
        var manager = ServerRuntime.get(server);
        var network = manager.participantNetwork();
        var connection = ((HostingCommonConnectionAccess) player.connection).veiled$connection();
        var contexts = manager.spatialContexts();
        var current = contexts.current(player);
        var context = current.context().orElseThrow();
        var lobby = manager.publicLobby().readyLobby().orElseThrow();
        var location = lobby.release().definition().spatial().locations().getFirst();
        var status = manager.tutorials().status(player.getUUID());
        if (status != Status.AVAILABLE || !contexts.canPublishDependents(player, context.id(), current.contextSequence())) {
            throw new AssertionError("Fixture requires a published lobby and available tutorial");
        }

        var initialTarget = contexts.guidance(player, "fixture-before-requests", location.target().target());
        network.disconnect(player.getUUID(), connection);
        try {
            send(player, new SelectLobbyDestinationPayload(context.id().value(), current.contextSequence(),
                context.metadataRevision(), location.id()));
            send(player, new LobbyTutorialActionPayload(context.id().value(), current.contextSequence(), Action.START));
            var target = contexts.guidance(player, initialTarget.targetId(), initialTarget.destination());
            if (target != initialTarget || manager.tutorials().status(player.getUUID()) != status) {
                throw new AssertionError("An obsolete connection's packets reached the installed lobby mutation handlers");
            }
        } finally {
            contexts.guidance(player, initialTarget.targetId(), null);
            network.join(player, connection);
        }
    }

    private static void send(ServerPlayer player, CustomPacketPayload payload) {
        player.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(payload));
    }

    private static boolean translated(ClientboundSystemChatPacket packet, String key) {
        return packet.content().getContents() instanceof TranslatableContents contents && contents.getKey().equals(key);
    }

    private static <P> List<P> outgoing(LobbyTestConnection connection, Class<P> type) {
        var packets = new ArrayList<P>();
        Object message;
        while ((message = connection.channel().readOutbound()) != null) {
            if (type.isInstance(message)) packets.add(type.cast(message));
            else ReferenceCountUtil.release(message);
        }
        return packets;
    }
}
