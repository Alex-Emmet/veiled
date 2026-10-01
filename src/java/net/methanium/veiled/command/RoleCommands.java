package net.methanium.veiled.command;

import java.util.concurrent.CompletableFuture;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.network.payload.RoleSetupPayload;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.server.level.ServerPlayer;

final class RoleCommands {
    private RoleCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("role").requires(VeiledPermissions::canAdminister)
            .then(Commands.literal("setup").requires(CommandAvailability.capability(CommandCapability.CONFIGURE_PLAYER))
                .executes(context -> CommandRunner.run(context, "Open role setup", () -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    GameManager manager = manager(context.getSource());
                    ServerPlayNetworking.send(player, new RoleSetupPayload(manager.roleSetupView(), true));
                })))
            .then(Commands.literal("enable").requires(CommandAvailability.capability(CommandCapability.ENABLE_ROLE))
                .then(Commands.argument("id", StringArgumentType.word()).suggests(RoleCommands::suggestEnable)
                    .executes(context -> CommandRunner.run(context, "Enable role", () -> {
                        String id = StringArgumentType.getString(context, "id");
                        manager(context.getSource()).setRoleEnabled(id, true);
                        CommandOutput.send(context.getSource(), "Enabled role '" + id + "'.");
                    }))))
            .then(Commands.literal("disable").requires(CommandAvailability.capability(CommandCapability.DISABLE_ROLE))
                .then(Commands.argument("id", StringArgumentType.word()).suggests(RoleCommands::suggestDisable)
                    .executes(context -> CommandRunner.run(context, "Disable role", () -> {
                        String id = StringArgumentType.getString(context, "id");
                        manager(context.getSource()).setRoleEnabled(id, false);
                        CommandOutput.send(context.getSource(), "Disabled role '" + id + "'.");
                    }))))
            .then(Commands.literal("list").executes(context -> {
                GameManager manager = manager(context.getSource());
                var enabled = manager.configuredRoleIds();
                CommandOutput.send(context.getSource(), "Next match role configuration");
                CommandOutput.send(context.getSource(), RoleRegistry.all().stream()
                    .map(RoleDefinition::id)
                    .map(id -> id + "=" + (enabled.contains(id) ? "enabled" : "disabled"))
                    .sorted().toList());
                return 1;
            })));
    }

    private static CompletableFuture<Suggestions> suggestEnable(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        GameManager manager = manager(context.getSource());
        return CommandSuggestions.suggest(builder, RoleRegistry.all().stream().map(RoleDefinition::id)
            .filter(id -> !manager.configuredRoleIds().contains(id)));
    }

    private static CompletableFuture<Suggestions> suggestDisable(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder, manager(context.getSource()).configuredRoleIds().stream());
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
