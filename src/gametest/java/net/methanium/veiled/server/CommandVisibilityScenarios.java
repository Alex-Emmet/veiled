package net.methanium.veiled.server;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.presentation.*;

import net.methanium.veiled.server.runtime.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import net.methanium.veiled.command.CommandAccess;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.minecraft.commands.Commands;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;

/** Exercises the actual server predicates and the packets sent to an administrator. */
public final class CommandVisibilityScenarios {
    private CommandVisibilityScenarios() {}

    public static void verify(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var manager = ServerRuntime.get(server);
        var player = helper.makeMockServerPlayerInLevel();
        var identity = new net.minecraft.server.players.NameAndId(player.getGameProfile());
        var packets = new ArrayList<ClientboundCommandsPacket>();
        var connection = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(connection);
        player.connection = new net.minecraft.server.network.ServerGamePacketListenerImpl(server, connection, player,
            net.minecraft.server.network.CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
                @Override public void send(net.minecraft.network.protocol.Packet<?> packet) {
                    if (packet instanceof ClientboundCommandsPacket commands) packets.add(commands);
                }
            };
        var synchronizer = new CommandVisibilitySynchronizer();
        var originalPending = manager.matchRuntime.pending();
        var originalActive = manager.matchRuntime.active();
        MapEditorWorkspace workspace = null;
        Runnable releasePreviewFixture = () -> {};
        try {
            helper.assertFalse(CommandAccess.canOpenEditor(player.createCommandSourceStack()),
                "Specialized predicates must deny non-administrators");
            server.getPlayerList().op(identity, java.util.Optional.of(
                net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), java.util.Optional.empty());
            var source = player.createCommandSourceStack();
            synchronizer.synchronize(player);
            var waiting = tree(packets.getLast(), server);
            present(waiting, "map", "create");
            absent(waiting, "match", "stop");
            absent(waiting, "map", "editor");
            absent(waiting, "editor", "save");
            present(waiting, "role", "next", "set");
            present(waiting, "role", "next", "list");
            absent(waiting, "role", "set");
            absent(waiting, "match", "pause");
            absent(waiting, "match", "resume");
            absent(waiting, "match", "phase", "skip");
            absent(waiting, "match", "time", "add");
            int sent = packets.size();
            synchronizer.synchronize(player);
            helper.assertTrue(packets.size() == sent, "Unchanged capabilities must not resend the tree");

            String id = "command_visibility_" + UUID.randomUUID().toString().replace("-", "");
            var origin = manager.worldHost.lobby().position();
            var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
                new CircularPlayArea(origin.x(), origin.z(), 3), origin,
                List.of(new PlayerSlot(origin, origin)), List.of(origin), GameConfigs.standard(), 1);
            var runtime = new RuntimeMap(map, id, helper.getLevel(), WorldPurpose.EDIT);
            manager.editorRuntimes.bind(player.getUUID(), runtime);
            manager.mapAdmin.create(player, id, id, map.playArea(), origin);
            workspace = manager.mapAdmin.workspaceFor(player.getUUID());
            synchronizer.synchronize(player);
            var editing = tree(packets.getLast(), server);
            absent(editing, "match", "start");
            absent(editing, "map", "create");
            absent(editing, "map", "preview", "id");
            present(editing, "editor", "save");
            present(editing, "editor", "cancel");
            helper.assertFalse(CommandAccess.canStartMatch(server.createCommandSourceStack()),
                "Another administrator's editor must block console startup too");
            var dispatcher = server.getCommands().getDispatcher();
            var staleUndo = dispatcher.parse("veiled editor undo", source);
            workspace.beginSave();
            synchronizer.synchronize(player);
            var saving = tree(packets.getLast(), server);
            absent(saving, "editor", "undo");
            absent(saving, "editor", "set");
            absent(saving, "editor", "slot");
            absent(saving, "editor", "save");
            absent(saving, "editor", "cancel");
            present(saving, "editor", "status");
            present(saving, "editor", "validate");
            try {
                helper.assertTrue(dispatcher.execute(staleUndo) == 0,
                    "Execution must recheck a context parsed before saving");
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException failure) {
                throw new AssertionError(failure);
            }
            try {
                manager.mapOperations().cancelMapEditor(player);
                throw new AssertionError("Cancellation must reject a saving workspace");
            } catch (VeiledOperationException expected) {
                helper.assertTrue(workspace.state() == MapEditorWorkspace.State.SAVING,
                    "Rejected cancellation must retain the workspace");
            }
            workspace.endSave();
            manager.mapAdmin.cancel(player);
            manager.editorRuntimes.remove(player.getUUID());

            var staleReservation = dispatcher.parse("veiled role next set CommandAdmin soldier", source);
            manager.matchRuntime.replacePendingForFixture(new MatchStartupCoordinator.PendingMatchStart(
                net.methanium.veiled.game.session.state.MatchId.create()));
            synchronizer.synchronize(player);
            var preparing = tree(packets.getLast(), server);
            present(preparing, "match", "stop");
            absent(preparing, "map", "create");
            absent(preparing, "settings", "set");
            absent(preparing, "role", "next", "set");
            absent(preparing, "role", "next", "clear");
            present(preparing, "role", "next", "list");
            present(preparing, "role", "next", "validate");
            try {
                helper.assertTrue(dispatcher.execute(staleReservation) == 0,
                    "A reservation parsed before startup must recheck the allocation lock");
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException failure) {
                throw new AssertionError(failure);
            }
            manager.matchRuntime.replacePendingForFixture(originalPending);

            var topology = net.methanium.veiled.game.session.state.AcousticSessionFixture.emptyTopology();
            var prepared = new net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime(runtime,
                new net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime(helper.getLevel(), topology),
                new net.methanium.veiled.position.RuntimePositionPlan(Map.of()));
            var counts = new net.methanium.veiled.game.content.role.roster.model.RosterCounts(1, 0, 0, 0);
            var roster = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(counts, Set.of("soldier"));
            var session = manager.sessions.create(net.methanium.veiled.game.session.state.MatchId.create(), GameConfigs.standard(), roster,
                List.of(player.getUUID()), Set.of(player.getUUID()), Map.of(player.getUUID(), "CommandAdmin"), prepared,
                new net.methanium.veiled.game.content.role.roster.model.RoleRoster(Map.of(), List.of(), counts),
                net.methanium.veiled.game.content.setup.MatchSetupPlan.empty(), 1);
            manager.matchRuntime.replaceForFixture(new net.methanium.veiled.server.lifecycle.ActiveMatch(session, prepared));
            synchronizer.synchronize(player);
            var playing = tree(packets.getLast(), server);
            absent(playing, "map", "edit");
            absent(playing, "map", "clone");
            absent(playing, "map", "reload");
            absent(playing, "roster", "counts");
            absent(playing, "config", "reload");
            present(playing, "match", "status");
            present(playing, "map", "list");
            present(playing, "role", "next", "set");
            absent(playing, "role", "set");
            absent(playing, "match", "pause");
            manager.matchRuntime.replaceForFixture(originalActive);

            releasePreviewFixture = manager.previews.retainDeferredFixture(player, runtime);
            synchronizer.synchronize(player);
            absent(tree(packets.getLast(), server), "map", "reload");
            present(tree(packets.getLast(), server), "maintenance", "cleanup", "retry");
            releasePreviewFixture.run();
            synchronizer.synchronize(player);
            var cleaned = tree(packets.getLast(), server);
            present(cleaned, "map", "reload");
            present(cleaned, "map", "create");
            present(cleaned, "settings", "set");
            absent(cleaned, "maintenance", "cleanup", "retry");
        } finally {
            manager.matchRuntime.replacePendingForFixture(originalPending);
            manager.matchRuntime.replaceForFixture(originalActive);
            if (workspace != null) {
                if (workspace.state() == MapEditorWorkspace.State.SAVING) workspace.endSave();
            }
            releasePreviewFixture.run();
            manager.mapAdmin.cancel(player);
            manager.editorRuntimes.remove(player.getUUID());
            server.getPlayerList().deop(identity);
            player.discard();
        }
        helper.succeed();
    }

    private static CommandNode<Object> tree(ClientboundCommandsPacket packet, net.minecraft.server.MinecraftServer server) {
        return packet.getRoot(Commands.createValidationContext(server.registryAccess()),
            new ClientboundCommandsPacket.NodeBuilder<Object>() {
                public ArgumentBuilder<Object, ?> createLiteral(String id) { return LiteralArgumentBuilder.literal(id); }
                public ArgumentBuilder<Object, ?> createArgument(String id,
                        com.mojang.brigadier.arguments.ArgumentType<?> type, net.minecraft.resources.Identifier suggestions) {
                    return RequiredArgumentBuilder.argument(id, type);
                }
                public ArgumentBuilder<Object, ?> configure(ArgumentBuilder<Object, ?> builder,
                        boolean executable, boolean restricted) {
                    return executable ? builder.executes(context -> 1) : builder;
                }
            });
    }

    private static void present(CommandNode<?> root, String... path) {
        if (path(root, path) == null) throw new AssertionError("Missing client command: " + String.join(" ", path));
    }

    private static void absent(CommandNode<?> root, String... path) {
        if (path(root, path) != null) throw new AssertionError("Unavailable client command: " + String.join(" ", path));
    }

    private static CommandNode<?> path(CommandNode<?> root, String... path) {
        CommandNode<?> node = root.getChild("veiled");
        for (String name : path) node = node == null ? null : node.getChild(name);
        return node;
    }
}
