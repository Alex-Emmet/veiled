package net.methanium.veiled.command;

import java.util.Arrays;
import java.util.concurrent.CompletableFuture;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.config.GameSettingKey;
import net.methanium.veiled.network.payload.GameSettingsPayload;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class SettingsCommands {
    private SettingsCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var settings = Commands.literal("settings").requires(CommandAccess::administrator);
        settings.then(Commands.literal("edit").requires(CommandAccess::administratorPlayer)
            .executes(context -> CommandRunner.run(context, "Open game settings", () -> {
                var source = context.getSource();
                ServerPlayNetworking.send(source.getPlayerOrException(),
                    new GameSettingsPayload(manager(source).gameSettingsView(), true));
            })));
        settings.then(Commands.literal("show").executes(context -> CommandRunner.run(context, "Show game settings", () -> {
            var manager = manager(context.getSource());
            var map = manager.maps().require(manager.waitingConfig().mapId());
            var overrides = manager.waitingConfig().gameOverrides();
            var effective = manager.effectiveGameConfig();
            CommandOutput.sendTranslated(context.getSource(), "command.veiled.settings.heading", map.id());
            for (GameSettingKey key : GameSettingKey.values()) {
                Object override = key.overrideValue(overrides);
                CommandOutput.sendTranslated(context.getSource(), "command.veiled.settings.value", key.id(), key.format(key.value(effective)),
                    net.minecraft.network.chat.Component.translatable(override == null
                        ? "command.veiled.settings.map_default" : "command.veiled.settings.custom"));
            }
        })));
        settings.then(Commands.literal("set")
            .then(Commands.argument("setting", StringArgumentType.word()).suggests(SettingsCommands::settings)
                .then(Commands.argument("value", StringArgumentType.word()).suggests(SettingsCommands::currentValue)
                    .executes(context -> CommandRunner.run(context, "Set game setting", () -> {
                        var source = context.getSource();
                        var key = GameSettingKey.require(StringArgumentType.getString(context, "setting"));
                        manager(source).setGameOverride(key, StringArgumentType.getString(context, "value"));
                        CommandOutput.sendTranslated(source, "command.veiled.settings.updated", key.id());
                    })))));
        var clear = Commands.literal("clear");
        clear.then(Commands.literal("all").executes(context -> CommandRunner.run(context, "Clear game settings", () -> {
            manager(context.getSource()).clearGameOverrides();
            CommandOutput.sendTranslated(context.getSource(), "command.veiled.settings.cleared_all");
        })));
        clear.then(Commands.argument("setting", StringArgumentType.word()).suggests(SettingsCommands::overrides)
            .executes(context -> CommandRunner.run(context, "Clear game setting", () -> {
                var source = context.getSource();
                var key = GameSettingKey.require(StringArgumentType.getString(context, "setting"));
                manager(source).clearGameOverride(key);
                CommandOutput.sendTranslated(source, "command.veiled.settings.cleared", key.id());
            })));
        settings.then(clear);
        root.then(settings);
    }

    private static CompletableFuture<Suggestions> settings(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder, Arrays.stream(GameSettingKey.values()).map(GameSettingKey::id));
    }

    private static CompletableFuture<Suggestions> overrides(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        var values = manager(context.getSource()).waitingConfig().gameOverrides();
        return CommandSuggestions.suggest(builder, Arrays.stream(GameSettingKey.values())
            .filter(key -> key.overrideValue(values) != null).map(GameSettingKey::id));
    }

    private static CompletableFuture<Suggestions> currentValue(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        try {
            var key = GameSettingKey.require(StringArgumentType.getString(context, "setting"));
            builder.suggest(key.inputValue(key.value(manager(context.getSource()).effectiveGameConfig())));
        } catch (RuntimeException ignored) {
            // The setting argument may not name a valid key yet.
        }
        return builder.buildFuture();
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
