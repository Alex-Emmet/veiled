package net.methanium.veiled.command;

import net.methanium.veiled.command.admin.*;
import net.methanium.veiled.command.diagnostics.*;
import net.methanium.veiled.command.map.*;
import net.methanium.veiled.command.match.*;
import net.methanium.veiled.command.setup.*;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;

public final class VeiledCommands {
    private VeiledCommands() {}

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            var root = commandTree();

            root.then(Commands.literal("help").executes(context -> showHelp(dispatcher, context, ""))
                .then(Commands.argument("path", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                    .executes(context -> showHelp(dispatcher, context,
                        com.mojang.brigadier.arguments.StringArgumentType.getString(context, "path")))));
            dispatcher.register(root);
        });
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<net.minecraft.commands.CommandSourceStack> commandTree() {
        var root = Commands.literal("veiled");
        ParticipationCommands.register(root);
        ObserverCommands.register(root);
        MatchCommands.register(root);
        PlayerAdminCommands.register(root);
        RosterCommands.register(root);
        RoleCommands.register(root);
        SettingsCommands.register(root);
        MapCommands.register(root);
        EditorCommands.register(root);
        ConfigCommands.register(root);
        AuditCommands.register(root);
        MaintenanceCommands.register(root);
        AcousticDebugCommands.register(root);
        PerformanceCommands.register(root);
        var visibleRoot = Commands.literal("veiled");
        for (var child : root.getArguments()) visibleRoot.then(hideEmptyBranches(child));
        return visibleRoot;
    }

    /** A branch is available only when it leads to an executable command. */
    private static com.mojang.brigadier.tree.CommandNode<net.minecraft.commands.CommandSourceStack> hideEmptyBranches(
            com.mojang.brigadier.tree.CommandNode<net.minecraft.commands.CommandSourceStack> node) {
        var children = node.getChildren().stream().map(VeiledCommands::hideEmptyBranches).toList();
        var builder = node.createBuilder();
        if (node.getCommand() == null && node.getRedirect() == null)
            builder.requires(source -> node.canUse(source) && children.stream().anyMatch(child -> child.canUse(source)));
        for (var child : children) builder.then(child);
        return builder.build();
    }

    private static int showHelp(com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack> dispatcher,
            com.mojang.brigadier.context.CommandContext<net.minecraft.commands.CommandSourceStack> context, String path) {
        return CommandRunner.run(context, "Show command help", () -> {
            var source = context.getSource();
            var node = dispatcher.getRoot().getChild("veiled");
            String prefix = "/veiled";
            for (String name : path.trim().split("\\s+")) {
                if (name.isEmpty()) continue;
                node = node.getChild(name);
                if (node == null || !node.canUse(source)) throw new IllegalArgumentException("Command branch is unavailable: " + name);
                prefix += " " + name;
            }
            for (String usage : dispatcher.getSmartUsage(node, source).values()) CommandOutput.send(source, prefix + " " + usage);
        });
    }
}
