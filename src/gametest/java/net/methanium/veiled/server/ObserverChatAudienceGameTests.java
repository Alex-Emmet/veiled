package net.methanium.veiled.server;

import net.methanium.veiled.server.presentation.ChatBroadcastProbe;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.server.audience.ObserverEntry;
import net.methanium.veiled.audience.ObserverMode;
import net.methanium.veiled.server.chat.ChatAudiencePolicy;
import net.methanium.veiled.server.chat.ChatAudienceService;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.NameAndId;

public final class ObserverChatAudienceGameTests {
    @GameTest public void observerMembershipUsesCurrentConnectionsWithoutVoiceRoutes(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var manager = ServerRuntime.get(server);
        var observer = ObserverTestMatch.player(manager, "ChatObserver");
        var admin = ObserverTestMatch.player(manager, "ChatAdmin");
        var participant = ObserverTestMatch.player(manager, "ChatParticipant");
        var lobby = ObserverTestMatch.player(manager, "ChatLobby");
        var adminIdentity = new NameAndId(admin.getGameProfile());
        var pos = helper.absolutePos(new BlockPos(1, 2, 1));
        var spawn = new PositionRegion(pos.getX() + .5, pos.getY(), pos.getZ() + .5, 0, 0, 1);
        try (var match = new ObserverTestMatch(manager, helper.getLevel(), spawn, List.of(participant.getUUID()))) {
            server.getPlayerList().op(adminIdentity, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), java.util.Optional.empty());
            manager.observerLifecycle().observe(observer, ObserverMode.NORMAL);
            manager.observerLifecycle().observe(admin, ObserverMode.ADMIN);
            manager.voice().setMuted(observer.getUUID(), true);
            admin.setPos(observer.getX() + 100, observer.getY(), observer.getZ());
            match.session.player(participant.getUUID()).markDead();
            ChatAudienceService.broadcast(server, () -> {
                var frame = ChatAudienceService.frameForCurrentBroadcast();
                var from = frame.member(observer);
                helper.assertTrue(from.active() && frame.member(admin).active(), "Both observer modes must be admitted");
                helper.assertTrue(ChatAudiencePolicy.mayDeliver(from, frame.member(admin), false, false),
                    "Muted observers without a voice route may send text to distant administrators");
                helper.assertFalse(ChatAudiencePolicy.mayDeliver(from, frame.member(participant), false, true),
                    "Dead participants must not receive observer-only text");
                helper.assertTrue(ChatAudiencePolicy.mayDeliver(from, frame.member(participant), true, false),
                    "Public messages retain their audience");
                helper.assertTrue(ChatAudiencePolicy.mayDeliver(from, from, false, false), "Sender echo remains available");
                var cookie = CommonListenerCookie.createInitial(observer.getGameProfile(), false);
                var replaced = new ServerPlayer(server, server.overworld(), cookie.gameProfile(), cookie.clientInformation());
                helper.assertFalse(frame.member(replaced).active(), "An uncaptured connection with the same UUID is inactive");
            });
            assertBroadcast(helper, server, observer, admin, participant, "observer message", false);
            assertBroadcast(helper, server, observer, admin, participant, "!public message", true);
            var pending = pendingEvacuations(manager);
            var previousPending = pending.put(observer.getUUID(), match.session.matchId());
            try {
                ChatAudienceService.broadcast(server, () -> helper.assertFalse(
                    ChatAudienceService.frameForCurrentBroadcast().member(observer).active(), "Pending evacuation revokes chat admission"));
            } finally {
                if (previousPending == null) pending.remove(observer.getUUID());
                else pending.put(observer.getUUID(), previousPending);
            }
            var activeMatch = manager.matchRuntime.active();
            manager.matchRuntime.replaceForFixture(null);
            try {
                manager.spatialContexts().clear(participant);
                manager.spatialContexts().clear(lobby);
                net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).unmanaged(participant);
                net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).unmanaged(lobby);
                ChatAudienceService.broadcast(server, () -> {
                    var frame = ChatAudienceService.frameForCurrentBroadcast();
                    helper.assertTrue(frame.localAudienceAllows(participant, lobby), "Established no-match lobby identities retain public fallback");
                    helper.assertFalse(frame.member(observer).active(), "A registered observer cannot use the no-match fallback");
                    helper.assertFalse(frame.localAudienceAllows(observer, participant), "Stale observation is not lobby chat");
                });
            } finally { manager.matchRuntime.replaceForFixture(activeMatch); }
            var current = manager.observers().find(observer.getUUID()).orElseThrow();
            manager.observers().register(new ObserverEntry(observer.getUUID(), MatchId.create(), ObserverMode.NORMAL, java.util.UUID.randomUUID()), false);
            try {
                ChatAudienceService.broadcast(server, () -> helper.assertFalse(
                    ChatAudienceService.frameForCurrentBroadcast().member(observer).active(), "A stale match association is inactive"));
            } finally { manager.observers().register(current, false); }
        } finally {
            manager.voice().setMuted(observer.getUUID(), false);
            server.getPlayerList().deop(adminIdentity);
            server.getPlayerList().remove(observer);
            server.getPlayerList().remove(admin);
            server.getPlayerList().remove(participant);
            server.getPlayerList().remove(lobby);
        }
        helper.succeed();
    }

    @GameTest public void proximityChatFollowsExactCurrentVoiceConnections(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var manager = ServerRuntime.get(server);
        var registry = net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server);
        var speaker = ObserverTestMatch.player(manager, "ChatSpeaker");
        var listener = ObserverTestMatch.player(manager, "ChatListener");
        var silent = ObserverTestMatch.player(manager, "ChatSilent");
        var cookie = CommonListenerCookie.createInitial(listener.getGameProfile(), false);
        var replaced = new ServerPlayer(server, helper.getLevel(), cookie.gameProfile(), cookie.clientInformation());
        var context = net.methanium.veiled.spatial.SpatialContextId.create();
        var activeMatch = manager.matchRuntime.active();
        manager.matchRuntime.replaceForFixture(null);
        var lease = registry.open(context);
        try {
            var epochs = new java.util.HashMap<UUID, Long>();
            for (var player : List.of(speaker, listener, silent)) {
                manager.spatialContexts().attach(player, new net.methanium.veiled.spatial.SpatialContextView(context,
                    net.methanium.veiled.spatial.SpatialContextKind.EDITOR, player.level().dimension().identifier().toString(), "chat-test", 0, 0));
                epochs.put(player.getUUID(), registry.attach(player, player.getUUID(), context,
                    net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Status.ACTIVE,
                    net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Role.PARTICIPANT));
            }
            var audible = java.util.Map.of(speaker.getUUID(), java.util.Set.of(listener.getUUID()));
            lease.sink().replace(new net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceSnapshot(epochs.keySet(), audible), epochs);
            assertProximityBroadcast(helper, server, speaker, "nearby message", java.util.Map.of(
                speaker, true, listener, true, silent, false));
            assertProximityBroadcast(helper, server, speaker, "!global message", java.util.Map.of(
                speaker, true, listener, true, silent, true));

            epochs.put(listener.getUUID(), registry.attach(replaced, listener.getUUID(), context,
                net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Status.ACTIVE,
                net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Role.PARTICIPANT));
            lease.sink().replace(new net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceSnapshot(epochs.keySet(), audible), epochs);
            var spatial = registry.snapshot();
            helper.assertTrue(net.methanium.veiled.server.chat.ChatSpatialAudience.mayHear(spatial, speaker, replaced),
                "The replacement connection inherits the acoustic route");
            helper.assertFalse(net.methanium.veiled.server.chat.ChatSpatialAudience.mayHear(spatial, speaker, listener),
                "The replaced connection object loses the route even though its UUID still matches");
            assertProximityBroadcast(helper, server, speaker, "after replacement", java.util.Map.of(
                speaker, true, listener, false, silent, false));
        } finally {
            lease.close();
            manager.matchRuntime.replaceForFixture(activeMatch);
            for (var player : List.of(speaker, listener, silent)) {
                manager.spatialContexts().clear(player);
                server.getPlayerList().remove(player);
            }
        }
        helper.succeed();
    }

    private static void assertProximityBroadcast(GameTestHelper helper, net.minecraft.server.MinecraftServer server,
            ServerPlayer source, String body, java.util.Map<ServerPlayer, Boolean> expected) {
        try (var probe = new ChatBroadcastProbe()) {
            server.getPlayerList().broadcastChatMessage(signedMessage(source, body), source,
                net.minecraft.network.chat.ChatType.bind(net.minecraft.network.chat.ChatType.CHAT, source));
            expected.forEach((player, delivered) -> helper.assertTrue((probe.deliveredTo(player) != null) == delivered,
                "Unexpected proximity chat delivery for " + player.getGameProfile().name() + ": " + body));
        }
    }

    @GameTest public void nestedBroadcastRestoresFrameEvenWhenInnerOperationFails(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        ChatAudienceService.broadcast(server, () -> {
            var outer = ChatAudienceService.frameForCurrentBroadcast();
            try {
                ChatAudienceService.broadcast(server, () -> {
                    helper.assertFalse(ChatAudienceService.frameForCurrentBroadcast() == outer, "Nested broadcasts have their own frame");
                    throw new IllegalStateException("nested test failure");
                });
                throw new AssertionError("Nested failure was swallowed");
            } catch (IllegalStateException expected) {
                helper.assertTrue(ChatAudienceService.frameForCurrentBroadcast() == outer, "The outer frame must be restored");
            }
        });
        try {
            ChatAudienceService.frameForCurrentBroadcast();
            throw new AssertionError("Broadcast frame leaked after completion");
        } catch (IllegalStateException expected) {
            helper.succeed();
        }
    }
    @SuppressWarnings("unchecked")
    private static java.util.Map<UUID, MatchId> pendingEvacuations(GameManager manager) {
        try {
            var field = net.methanium.veiled.server.observer.ObserverCoordinator.class.getDeclaredField("evacuating");
            field.setAccessible(true);
            return (java.util.Map<UUID, MatchId>) field.get(manager.observerLifecycle());
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static net.minecraft.network.chat.PlayerChatMessage signedMessage(ServerPlayer source, String body) {
        var unsigned = net.minecraft.network.chat.PlayerChatMessage.unsigned(source.getUUID(), body);
        return new net.minecraft.network.chat.PlayerChatMessage(unsigned.link(),
            new net.minecraft.network.chat.MessageSignature(new byte[net.minecraft.network.chat.MessageSignature.BYTES]),
            unsigned.signedBody(), null, unsigned.filterMask());
    }

    private static void assertBroadcast(GameTestHelper helper, net.minecraft.server.MinecraftServer server,
            ServerPlayer source, ServerPlayer admin, ServerPlayer participant, String body, boolean publicMessage) {
        var message = signedMessage(source, body);
        try (var probe = new ChatBroadcastProbe()) {
            server.getPlayerList().broadcastChatMessage(message, source,
                net.minecraft.network.chat.ChatType.bind(net.minecraft.network.chat.ChatType.CHAT, source));
            helper.assertTrue(probe.original() == message, "The original signed message reaches the vanilla factory");
            helper.assertTrue(probe.outgoing() instanceof net.minecraft.network.chat.OutgoingChatMessage.Player player
                && player.message() == message && player.message().signedContent().equals(body),
                "The outgoing message retains the original signature and body");
            helper.assertTrue(probe.deliveredTo(source) == probe.outgoing(), "Sender echo uses the same outgoing object");
            helper.assertTrue(probe.deliveredTo(admin) == probe.outgoing(), "Observer recipient gets the same outgoing object");
            helper.assertTrue((probe.deliveredTo(participant) == probe.outgoing()) == publicMessage,
                "Only public observer messages reach participants");
        }
    }

}
