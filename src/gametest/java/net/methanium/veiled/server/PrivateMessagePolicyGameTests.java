package net.methanium.veiled.server;

import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.CommandSource;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.players.NameAndId;

public final class PrivateMessagePolicyGameTests {
    @GameTest
    public void policyAndVanillaAliasesRejectOrdinaryPrivateChannels(GameTestHelper helper) {
        var sender = mockPlayer(helper, "pm_sender");
        var receiver = mockPlayer(helper, "pm_receiver");
        var administrator = mockPlayer(helper, "pm_admin");
        var server = helper.getLevel().getServer();
        var adminIdentity = new NameAndId(administrator.getGameProfile());
        var messages = new ArrayList<Component>();
        var output = new CommandSource() {
            public void sendSystemMessage(Component message) { messages.add(message); }
            public boolean acceptsSuccess() { return true; }
            public boolean acceptsFailure() { return true; }
            public boolean shouldInformAdmins() { return false; }
        };
        var source = sender.createCommandSourceStack().withPermission(PermissionSet.NO_PERMISSIONS).withSource(output);
        var team = server.getScoreboard().addPlayerTeam("pm_" + sender.getUUID().toString().substring(0, 8));
        try {
            server.getPlayerList().op(adminIdentity, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), java.util.Optional.empty());
            helper.assertFalse(PrivateMessagePolicy.allowed(source, List.of(receiver)), "Players must not privately message players");
            helper.assertTrue(PrivateMessagePolicy.allowed(source, List.of(administrator)), "Players may contact administrators");
            var adminSource = administrator.createCommandSourceStack().withPermission(PermissionSet.ALL_PERMISSIONS);
            helper.assertTrue(PrivateMessagePolicy.allowed(adminSource, List.of(receiver)), "Administrators may reply to players");
            helper.assertTrue(PrivateMessagePolicy.allowed(adminSource, List.of(administrator)), "Administrators may message administrators");
            helper.assertTrue(PrivateMessagePolicy.allowed(server.createCommandSourceStack(), List.of(receiver)), "Console may message players");
            helper.assertFalse(PrivateMessagePolicy.allowed(source, List.of(administrator, receiver)), "Mixed selections must reject the whole message");
            helper.assertTrue(PrivateMessagePolicy.allowed(source, List.of(sender, administrator)), "The sender is excluded from team recipient checks");
            server.getScoreboard().addPlayerToTeam(sender.getScoreboardName(), team);
            server.getScoreboard().addPlayerToTeam(receiver.getScoreboardName(), team);
            for (String alias : List.of("msg", "tell", "w", "minecraft:msg"))
                server.getCommands().performPrefixedCommand(source, alias + " " + receiver.getGameProfile().name() + " policy_probe");
            server.getCommands().performPrefixedCommand(source, "teammsg policy_probe");
            server.getCommands().performPrefixedCommand(source, "tm policy_probe");
            helper.runAfterDelay(3, () -> {
                try {
                    long rejected = messages.stream().filter(message -> message.getString().contains("Private messages may only")
                        || message.getString().contains("error.veiled.chat.admin_only")).count();
                    boolean namespaced = server.getCommands().getDispatcher().getRoot().getChild("minecraft:msg") != null;
                    helper.assertTrue(rejected == (namespaced ? 6 : 5), "All available vanilla private aliases must invoke the policy, got " + messages);
                    if (!namespaced) helper.assertTrue(messages.stream().anyMatch(message -> message.getString().contains("Unknown")
                        || message.getString().contains("command.unknown.command")), "Unavailable namespaced aliases must be rejected");
                    helper.succeed();
                } finally {
                    server.getScoreboard().removePlayerTeam(team);
                    server.getPlayerList().deop(adminIdentity);
                    sender.discard(); receiver.discard(); administrator.discard();
                }
            });
        } catch (Throwable failure) {
            server.getScoreboard().removePlayerTeam(team);
            server.getPlayerList().deop(adminIdentity);
            sender.discard(); receiver.discard(); administrator.discard();
            throw failure;
        }
    }

    private static net.minecraft.server.level.ServerPlayer mockPlayer(GameTestHelper helper, String name) {
        var cookie = net.minecraft.server.network.CommonListenerCookie.createInitial(
            new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), name), false);
        var player = new net.minecraft.server.level.ServerPlayer(helper.getLevel().getServer(), helper.getLevel(), cookie.gameProfile(), cookie.clientInformation());
        var connection = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(connection);
        helper.getLevel().getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        return player;
    }
}
