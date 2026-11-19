package net.methanium.veiled.server;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.server.observer.*;

import net.methanium.veiled.game.knowledge.information.delivery.Observation;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerPresence;
import net.methanium.veiled.server.audience.ObserverMode;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Real client entity tracking, render-state extraction and tab formatting across stationary transitions. */
@SuppressWarnings({"UnstableApiUsage", "rawtypes", "unchecked"})
public final class ObserverVisibilityClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var match = new ObserverTestMatch[1];
        var subject = new ServerPlayer[1];
        UUID[] ids = new UUID[2];
        var spawn = new PositionRegion(.5, -60, .5, 0, 0, 1);
        try (var world = context.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            context.waitFor(client -> client.player != null && client.gui.screen() == null);
            context.waitTicks(5);
            ids[0] = context.computeOnClient(client -> client.player.getUUID());
            try {
                world.runOnServer(server -> {
                    var manager = ServerRuntime.get(server);
                    var viewer = server.getPlayerList().getPlayer(ids[0]);
                    subject[0] = ObserverTestMatch.player(manager, "HiddenObserver");
                    ids[1] = subject[0].getUUID();
                    match[0] = new ObserverTestMatch(manager, server.overworld(), spawn, List.of(ids[0]));
                    viewer.connection.teleport(spawn.x(), spawn.y(), spawn.z(), 0, 0);
                    manager.observerLifecycle().observe(subject[0], ObserverMode.NORMAL);
                    subject[0].setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
                    subject[0].setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, new ItemStack(Items.TORCH));
                    manager.tabs.publish(true);
                });
                context.waitFor(client -> ClientAudienceState.presence(ids[1]) == PlayerPresence.OBSERVER);
                context.waitTicks(5);
                context.runOnClient(client -> {
                    if (client.level.getPlayerByUUID(ids[1]) != null) throw new AssertionError("Living participant received ordinary observer entity or equipment");
                    if (client.getConnection().getPlayerInfo(ids[1]) == null) throw new AssertionError("Hidden observer disappeared from tab list");
                });
                world.runOnServer(server -> {
                    match[0].session.player(ids[0]).markDead();
                    ServerRuntime.get(server).tabs.publish(true);
                });
                context.waitTicks(3);
                context.runOnClient(client -> {
                    if (ClientAudienceState.presence(ids[0]) != PlayerPresence.LIVING) throw new AssertionError("Tab list leaked an unrevealed death");
                });
                world.runOnServer(server -> {
                    match[0].session.presentation().revealLifeState(ids[0]);
                    ServerRuntime.get(server).tabs.publish(true);
                });
                context.waitFor(client -> ClientAudienceState.presence(ids[0]) == PlayerPresence.DEAD);
                context.runOnClient(client -> {
                    if (client.level.getPlayerByUUID(ids[1]) != null) throw new AssertionError("Ghost received an ordinary observer entity");
                    if (client.gui.hud.getTabList().getNameForDisplay(client.getConnection().getPlayerInfo(ids[0]))
                            .getStyle().getColor().getValue() != 0xF18B91) throw new AssertionError("Public death color is incorrect");
                });
                world.runOnServer(server -> {
                    var manager = ServerRuntime.get(server);
                    var viewer = server.getPlayerList().getPlayer(ids[0]);
                    if (viewer.gameMode.getGameModeForPlayer() != net.minecraft.world.level.GameType.ADVENTURE)
                        throw new AssertionError("Observation changed the ghost's game mode");
                    match[0].close();
                    match[0] = new ObserverTestMatch(manager, server.overworld(), spawn, List.of(UUID.randomUUID()));
                    manager.observerLifecycle().observe(subject[0], ObserverMode.NORMAL);
                    manager.observerLifecycle().observe(viewer, ObserverMode.NORMAL);
                    subject[0].connection.teleport(2.5, -60, .5, 0, 0);
                    ObserverTrackingRefresher.refreshViewer(viewer);
                });
                try {
                    context.waitFor(client -> ClientAudienceState.view() != null && client.level.getPlayerByUUID(ids[1]) != null);
                } catch (AssertionError failure) {
                    throw new AssertionError(context.computeOnClient(client -> "observer=" + ClientAudienceState.observing()
                        + ", inMatch=" + ClientAudienceState.inObservedMatch() + ", view=" + (ClientAudienceState.view() != null)
                        + ", entity=" + client.level.getPlayerByUUID(ids[1]) + ", presence=" + ClientAudienceState.presence(ids[1])), failure);
                }
                context.runOnClient(client -> {
                    var target = client.level.getPlayerByUUID(ids[1]);
                    AvatarRenderer renderer = (AvatarRenderer) client.getEntityRenderDispatcher().getRenderer(target);
                    var state = new AvatarRenderState();
                    renderer.extractRenderState(target, state, 1);
                    if (state.isInvisible || state.isInvisibleToPlayer) throw new AssertionError("Observer rendering must be opaque");
                    if (state.nameTag == null) throw new AssertionError("Observers must see one another's name tags");
                });
                world.runOnServer(server -> ServerRuntime.get(server).observerLifecycle().leave(server.getPlayerList().getPlayer(ids[0])));
                context.waitFor(client -> !ClientAudienceState.observing() && client.level.getPlayerByUUID(ids[1]) == null);
                world.runOnServer(server -> {
                    var identity = new net.minecraft.server.players.NameAndId(subject[0].getGameProfile());
                    server.getPlayerList().op(identity, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), java.util.Optional.empty());
                    ServerRuntime.get(server).observerLifecycle().observe(subject[0], ObserverMode.ADMIN);
                });
                context.waitFor(client -> ClientAudienceState.presence(ids[1]) == PlayerPresence.ADMIN_OBSERVER && client.level.getPlayerByUUID(ids[1]) != null);
                world.runOnServer(server -> ServerRuntime.get(server).observerLifecycle().observe(subject[0], ObserverMode.NORMAL));
                context.waitFor(client -> ClientAudienceState.presence(ids[1]) == PlayerPresence.OBSERVER && client.level.getPlayerByUUID(ids[1]) == null);
            } finally {
                world.runOnServer(server -> {
                    if (match[0] != null) match[0].close();
                    if (subject[0] != null) {
                        server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(subject[0].getGameProfile()));
                        server.getPlayerList().remove(subject[0]);
                    }
                    net.methanium.veiled.server.match.MinecraftPresentation.clearStaleMatchTeam(server);
                });
            }
        }
    }
}
