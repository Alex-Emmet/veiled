package net.methanium.veiled.server;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.ClientAudienceState;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.server.audience.ObserverMode;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.core.BlockPos;

@SuppressWarnings("UnstableApiUsage")
public final class ObserverRuntimeShutdownClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var match = new ObserverTestMatch[1];
        var owned = new RuntimeMap[1];
        UUID[] id = new UUID[1];
        UUID[] recapMatch = new UUID[1];
        try (var world = context.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort())) {
            try {
                try (var connection = world.connect()) {
                    context.waitFor(client -> client.player != null && client.gui.screen() == null);
                    context.waitTicks(5);
                    id[0] = context.computeOnClient(client -> client.player.getUUID());
                    world.runOnServer(server -> {
                        var manager = ServerRuntime.get(server);
                        owned[0] = manager.worldHost.createNewEditorWorld("observer_cleanup_" + UUID.randomUUID().toString().replace("-", ""), UUID.randomUUID(), 8);
                        var level = owned[0].level();
                        level.setBlock(new BlockPos(0, 79, 0), Blocks.STONE.defaultBlockState(), 2);
                        var spawn = new PositionRegion(.5, 80, .5, 0, 0, 1);
                        match[0] = new ObserverTestMatch(manager, level, spawn, List.of(UUID.randomUUID()), owned[0]);
                        manager.observe(server.getPlayerList().getPlayer(id[0]), ObserverMode.NORMAL);
                    });
                    context.waitFor(client -> ClientAudienceState.inObservedMatch() && ClientAudienceState.view() != null);
                }
                context.waitFor(client -> client.player == null);
                world.runOnServer(server -> {
                    var manager = ServerRuntime.get(server);
                    if (manager.observers().observing(id[0])) throw new AssertionError("Disconnect retained observer privileges");
                });
                try (var connection = world.connect()) {
                    context.waitFor(client -> client.player != null && client.gui.screen() == null);
                    context.waitTicks(5);
                    context.runOnClient(client -> {
                        if (ClientAudienceState.observing()) throw new AssertionError("Reconnect restored observer privileges");
                    });
                    world.runOnServer(server -> {
                        var manager = ServerRuntime.get(server);
                        var player = server.getPlayerList().getPlayer(id[0]);
                        if (!player.level().dimension().equals(manager.lobbyDimension()) || match[0].session.findPlayer(id[0]) != null)
                            throw new AssertionError("Reconnecting observer must remain a nonparticipant in the lobby");
                        manager.observe(player, ObserverMode.NORMAL);
                        recapMatch[0] = match[0].session.matchId().value();
                    });
                    context.waitFor(client -> ClientAudienceState.inObservedMatch());
                    world.runOnServer(server -> {
                        var manager = ServerRuntime.get(server);
                        manager.shutdown.faultInjector = stage -> {
                            if (stage == MatchShutdownStage.OBSERVER_EVACUATION) throw new IllegalStateException("Injected evacuation failure");
                        };
                        if (!manager.stopGame()) throw new AssertionError("Termination request was rejected");
                        if (manager.session() != match[0].session || server.getLevel(owned[0].level().dimension()) == null)
                            throw new AssertionError("Failed evacuation lost runtime ownership");
                        if (!manager.observers().observing(id[0])) throw new AssertionError("Injected evacuation unexpectedly completed");
                        manager.shutdown.finishRetryNotBeforeTick = Long.MAX_VALUE;
                    });
                    context.waitFor(client -> {
                        var entry = net.methanium.veiled.client.recap.ClientMatchRecapStore.latest();
                        return entry != null && entry.header.key().matchId().equals(recapMatch[0]) && entry.recap != null;
                    });
                    context.runOnClient(client -> {
                        if (client.gui.screen() instanceof net.methanium.veiled.client.screen.MatchRecapScreen)
                            throw new AssertionError("Recap opened before observer evacuation and runtime release");
                    });
                    world.runOnServer(server -> {
                        var manager = ServerRuntime.get(server);
                        manager.shutdown.faultInjector = stage -> {};
                        manager.shutdown.finishRetryNotBeforeTick = 0;
                        var sender = manager.packetSender;
                        var failedOperationalSend = new java.util.concurrent.atomic.AtomicBoolean();
                        try {
                            var access = GameManager.class.getDeclaredField("lobbySetupAccess");
                            access.setAccessible(true);
                            ((java.util.Map<?, ?>) access.get(manager)).clear();
                        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
                        manager.packetSender = (recipient, payload) -> {
                            if (payload instanceof net.methanium.veiled.network.payload.setup.LobbySetupAccessPayload) {
                                failedOperationalSend.set(true);
                                throw new IllegalStateException("Injected operational failure");
                            }
                            sender.send(recipient, payload);
                        };
                        try { manager.tick(); }
                        finally { manager.packetSender = sender; }
                        if (!failedOperationalSend.get()) throw new AssertionError("Operational failure was not exercised");
                        if (manager.session() != null) throw new AssertionError("Operational failure prevented termination recovery");
                        if (server.getLevel(owned[0].level().dimension()) != null) throw new AssertionError("Observer prevented runtime release");
                        if (manager.observers().observing(id[0])) throw new AssertionError("Runtime release retained audience membership");
                        if (!server.getPlayerList().getPlayer(id[0]).level().dimension().equals(manager.lobbyDimension()))
                            throw new AssertionError("Observer was not evacuated before release");
                        owned[0] = null;
                        match[0] = null;
                    });
                    context.waitFor(client -> !ClientAudienceState.observing());
                    context.waitFor(client -> client.gui.screen() instanceof net.methanium.veiled.client.screen.MatchRecapScreen);
                    context.runOnClient(client -> {
                        var screen = (net.methanium.veiled.client.screen.MatchRecapScreen) client.gui.screen();
                        if (!screen.key().matchId().equals(recapMatch[0])) throw new AssertionError("Return opened the wrong recap");
                    });
                }
            } finally {
                world.runOnServer(server -> {
                    ServerRuntime.get(server).shutdown.faultInjector = stage -> {};
                    if (match[0] != null) match[0].close();
                    if (owned[0] != null) ServerRuntime.get(server).worldHost.release(owned[0]);
                });
            }
        }
    }
}
