package net.methanium.veiled.command.setup;

import net.methanium.veiled.command.*;

import java.util.concurrent.CompletableFuture;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.network.payload.setup.settings.GameSettingsPayload;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

public final class SettingsCommands {
    private SettingsCommands() {}

    public static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var settings = Commands.literal("settings").requires(CommandAccess::administrator);
        settings.then(Commands.literal("edit").requires(CommandAccess::canConfigureWaitingPlayer)
            .executes(context -> CommandRunner.run(context, "Open game settings", () -> {
                var source = context.getSource();
                var manager = manager(source);
                String id = manager.configuration().waitingConfig().mapId();
                if (id == null || manager.maps().get(id) == null) {
                    CommandOutput.sendTranslated(source, "command.veiled.maps.selected_unavailable", id == null ? "none" : id);
                } else {
                    var player = source.getPlayerOrException();
                    manager.setupAccess().sendSetupSnapshot(player, net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload.PUSH);
                    ServerPlayNetworking.send(player,
                        new GameSettingsPayload(manager.configuration().gameSettingsView(), true));
                }
            })));
        settings.then(Commands.literal("show").executes(context -> CommandRunner.run(context, "Show game settings", () -> {
            var manager = manager(context.getSource());
            var map = manager.maps().require(manager.configuration().waitingConfig().mapId());
            var overrides = manager.configuration().waitingConfig().gameOverrides();
            var effective = manager.configuration().effectiveGameConfig();
            CommandOutput.sendTranslated(context.getSource(), "command.veiled.settings.heading", map.id());
            for (var key : GameSettingCatalog.all()) {
                Object override = key.overrideValue(overrides);
                CommandOutput.sendTranslated(context.getSource(), "command.veiled.settings.value", key.id(), key.format(key.configuredValue(effective)),
                    net.minecraft.network.chat.Component.translatable(override == null
                        ? "command.veiled.settings.map_default" : "command.veiled.settings.custom"));
            }
        })));
        settings.then(Commands.literal("set").requires(CommandAccess::canConfigureWaiting)
            .then(Commands.argument("setting", StringArgumentType.word()).suggests(SettingsCommands::settings)
                .then(Commands.argument("value", StringArgumentType.word()).suggests(SettingsCommands::currentValue)
                    .executes(context -> CommandRunner.run(context, "Set game setting", () -> {
                        var source = context.getSource();
                        var key = GameSettingCatalog.require(StringArgumentType.getString(context, "setting"));
                        manager(source).configuration().setGameOverride(key.id(), StringArgumentType.getString(context, "value"));
                        CommandOutput.sendTranslated(source, "command.veiled.settings.updated", key.id());
                    })))));
        var clear = Commands.literal("clear").requires(CommandAccess::canConfigureWaiting);
        clear.then(Commands.literal("all").executes(context -> CommandRunner.run(context, "Clear game settings", () -> {
            manager(context.getSource()).configuration().clearGameOverrides();
            CommandOutput.sendTranslated(context.getSource(), "command.veiled.settings.cleared_all");
        })));
        clear.then(Commands.argument("setting", StringArgumentType.word()).suggests(SettingsCommands::overrides)
            .executes(context -> CommandRunner.run(context, "Clear game setting", () -> {
                var source = context.getSource();
                var key = GameSettingCatalog.require(StringArgumentType.getString(context, "setting"));
                manager(source).configuration().clearGameOverride(key.id());
                CommandOutput.sendTranslated(source, "command.veiled.settings.cleared", key.id());
            })));
        settings.then(clear);
        root.then(settings);
    }

    private static CompletableFuture<Suggestions> settings(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder, GameSettingCatalog.all().stream().map(definition -> definition.id()));
    }

    private static CompletableFuture<Suggestions> overrides(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        var values = manager(context.getSource()).configuration().waitingConfig().gameOverrides();
        return CommandSuggestions.suggest(builder, GameSettingCatalog.all().stream()
            .filter(key -> key.overrideValue(values) != null).map(definition -> definition.id()));
    }

    private static CompletableFuture<Suggestions> currentValue(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        try {
            var key = GameSettingCatalog.require(StringArgumentType.getString(context, "setting"));
            builder.suggest(key.inputValue(key.configuredValue(manager(context.getSource()).configuration().effectiveGameConfig())));
        } catch (RuntimeException ignored) {
            // The setting argument may not name a valid key yet.
        }
        return builder.buildFuture();
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
