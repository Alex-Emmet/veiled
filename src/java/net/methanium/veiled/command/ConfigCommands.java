package net.methanium.veiled.command;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.config.GameSettingKey;
import net.methanium.veiled.network.payload.GameSettingsPayload;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.server.level.ServerPlayer;

final class ConfigCommands {
    private ConfigCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("config").requires(VeiledPermissions::canAdminister)
            .then(Commands.literal("reload").requires(CommandAvailability.capability(CommandCapability.CONFIGURE_WAITING))
                .executes(context -> CommandRunner.run(context, "Reload config", () -> {
                    manager(context.getSource()).reloadConfig();
                    CommandOutput.send(context.getSource(), "Configuration reloaded.");
                })))
            .then(Commands.literal("save").requires(CommandAvailability.capability(CommandCapability.CONFIGURE_WAITING))
                .executes(context -> CommandRunner.run(context, "Save config", () -> {
                    manager(context.getSource()).saveConfig();
                    CommandOutput.send(context.getSource(), "Configuration saved.");
                })))
            .then(Commands.literal("show").requires(CommandAvailability.capability(CommandCapability.CONFIGURE_WAITING)).executes(context -> CommandRunner.run(context, "Show config info",
                () -> showConfigInfo(context.getSource()))))
            .then(Commands.literal("setup").requires(CommandAvailability.capability(CommandCapability.CONFIGURE_PLAYER))
                .executes(context -> CommandRunner.run(context, "Open game settings", () -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    ServerPlayNetworking.send(player, new GameSettingsPayload(
                        manager(context.getSource()).gameSettingsView(), true));
                })))
            .then(Commands.literal("set").requires(CommandAvailability.capability(CommandCapability.CONFIGURE_WAITING))
                .then(Commands.argument("setting", StringArgumentType.word()).suggests(ConfigCommands::settings)
                    .then(Commands.argument("value", StringArgumentType.word()).suggests(ConfigCommands::currentValue)
                        .executes(context -> CommandRunner.run(context, "Set game override", () -> {
                            var source = context.getSource();
                            GameSettingKey key = GameSettingKey.require(StringArgumentType.getString(context, "setting"));
                            manager(source).setGameOverride(key, StringArgumentType.getString(context, "value"));
                            CommandOutput.send(source, "Set game override '" + key.id() + "'.");
                        })))))
            .then(Commands.literal("clear").requires(CommandAvailability.capability(CommandCapability.CLEAR_CONFIG))
                .then(Commands.argument("setting", StringArgumentType.word()).suggests(ConfigCommands::overrides)
                    .executes(context -> CommandRunner.run(context, "Clear game override", () -> {
                        var source = context.getSource();
                        GameSettingKey key = GameSettingKey.require(StringArgumentType.getString(context, "setting"));
                        manager(source).clearGameOverride(key);
                        CommandOutput.send(source, "Cleared game override '" + key.id() + "'.");
                    }))))
            .then(Commands.literal("clear-all").requires(CommandAvailability.capability(CommandCapability.CLEAR_CONFIG))
                .executes(context -> CommandRunner.run(context, "Clear game overrides", () -> {
                    manager(context.getSource()).clearGameOverrides();
                    CommandOutput.send(context.getSource(), "Cleared all game overrides.");
                }))));
    }

    private static CompletableFuture<Suggestions> settings(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder, Arrays.stream(GameSettingKey.values()).map(GameSettingKey::id));
    }

    private static CompletableFuture<Suggestions> overrides(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        var values = manager(context.getSource()).waitingConfig().gameOverrides();
        return CommandSuggestions.suggest(builder, Arrays.stream(GameSettingKey.values())
            .filter(key -> key.overrideValue(values) != null).map(GameSettingKey::id));
    }

    private static CompletableFuture<Suggestions> currentValue(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        try {
            GameSettingKey key = GameSettingKey.require(StringArgumentType.getString(context, "setting"));
            String value = key.inputValue(key.value(manager(context.getSource()).effectiveGameConfig()));
            if (CommandSuggestions.matches(builder, value)) {
                builder.suggest(value, net.minecraft.network.chat.Component.literal("current value"));
            }
        } catch (RuntimeException ignored) {
            // The setting argument may not name a valid key yet.
        }
        return builder.buildFuture();
    }

    private static void showConfigInfo(CommandSourceStack source) {
        GameManager manager = manager(source);
        var map = manager.maps().require(manager.waitingConfig().mapId());
        var defaults = map.gameDefaults();
        var overrides = manager.waitingConfig().gameOverrides();
        var effective = manager.effectiveGameConfig();
        var lines = new ArrayList<String>();
        lines.add("Game configuration for map '" + map.id() + "':");
        for (GameSettingKey key : GameSettingKey.values()) {
            Object defaultValue = key.value(defaults);
            Object overrideValue = key.overrideValue(overrides);
            Object effectiveValue = key.value(effective);
            lines.add(key.id() + "=" + key.format(effectiveValue) + (overrideValue == null
                ? " [map]" : " [override; map=" + key.format(defaultValue) + "]"));
        }
        CommandOutput.send(source, lines);
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
