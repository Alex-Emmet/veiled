package net.methanium.veiled.command;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.methanium.veiled.config.RosterPreset;
import net.methanium.veiled.config.PresetRegistry;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import com.mojang.brigadier.arguments.StringArgumentType;

final class PresetCommands {
    private PresetCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var applyId = Commands.argument("id", StringArgumentType.word()).suggests(PresetCommands::allIds);
        applyId.executes(context -> CommandRunner.run(context, "Apply preset", () -> {
            String id = StringArgumentType.getString(context, "id");
            manager(context.getSource()).applyPreset(id);
            CommandOutput.send(context.getSource(), "Applied preset '" + id + "'.");
        }));
        applyId.then(Commands.argument("players", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1))
            .executes(context -> CommandRunner.run(context, "Apply preset", () -> {
                String id = StringArgumentType.getString(context, "id");
                int players = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "players");
                manager(context.getSource()).applyPreset(id, players);
                CommandOutput.send(context.getSource(), "Applied preset '" + id + "' for " + players + " players.");
            })));
        root.then(Commands.literal("preset").requires(VeiledPermissions::canAdminister)
            .then(Commands.literal("show")
                .executes(context -> CommandRunner.run(context, "Show preset", () ->
                    showCurrent(context.getSource())))
                .then(Commands.argument("id", StringArgumentType.word()).suggests(PresetCommands::allIds)
                    .executes(context -> CommandRunner.run(context, "Show preset", () ->
                        show(context.getSource(), StringArgumentType.getString(context, "id"))))))
            .then(Commands.literal("apply").requires(CommandAvailability.capability(CommandCapability.CONFIGURE_WAITING)).then(applyId))
            .then(Commands.literal("list").executes(context -> {
                CommandOutput.send(context.getSource(), "Presets: " + PresetRegistry.all().stream()
                    .map(RosterPreset::id).sorted().toList());
                return 1;
            })));
    }

    private static CompletableFuture<Suggestions> allIds(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder, PresetRegistry.all().stream().map(RosterPreset::id));
    }

    private static void show(CommandSourceStack source, String id) {
        RosterPreset preset = PresetRegistry.get(id);
        var lines = new ArrayList<String>();
        lines.add("Preset: " + preset.id());
        lines.add("Supported player counts: " + preset.countsByPlayerCount().entrySet().stream()
            .sorted(java.util.Map.Entry.comparingByKey())
            .map(entry -> entry.getKey() + "=" + entry.getValue()).toList());
        var roles = net.methanium.veiled.game.ContentCatalog.fromRegistries().possibleRoleIds(preset);
        lines.add("Possible roles (" + roles.size() + "): " + roles.stream().sorted().toList());
        CommandOutput.send(source, lines);
    }

    private static void showCurrent(CommandSourceStack source) {
        String sourcePreset = manager(source).waitingConfig().roster().sourcePresetId();
        if (sourcePreset == null) CommandOutput.send(source, "Next match roster configuration is custom.");
        else {
            CommandOutput.send(source, "Next match roster configuration was based on preset '" + sourcePreset + "'. Preset data follows.");
            show(source, sourcePreset);
        }
        CommandOutput.send(source, "Use /veiled roster show for the exact next match configuration.");
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
