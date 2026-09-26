package net.methanium.veiled.command;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.methanium.veiled.config.ArchetypePreset;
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
        root.then(Commands.literal("preset").requires(VeiledPermissions::canAdminister)
            .then(Commands.literal("show")
                .executes(context -> CommandRunner.run(context, "Show preset", () ->
                    show(context.getSource(), manager(context.getSource()).waitingConfig().presetId())))
                .then(Commands.argument("id", StringArgumentType.word()).suggests(PresetCommands::allIds)
                    .executes(context -> CommandRunner.run(context, "Show preset", () ->
                        show(context.getSource(), StringArgumentType.getString(context, "id"))))))
            .then(Commands.literal("select").requires(CommandAvailability::adminCanConfigure)
                .then(Commands.argument("id", StringArgumentType.word()).suggests(PresetCommands::selectableIds)
                    .executes(context -> CommandRunner.run(context, "Select preset", () -> {
                        String id = StringArgumentType.getString(context, "id");
                        manager(context.getSource()).selectPreset(id);
                        CommandOutput.send(context.getSource(), "Selected preset '" + id + "'.");
                    }))))
            .then(Commands.literal("list").executes(context -> {
                CommandOutput.send(context.getSource(), "Presets: " + PresetRegistry.all().stream()
                    .map(ArchetypePreset::id).sorted().toList());
                return 1;
            })));
    }

    private static CompletableFuture<Suggestions> allIds(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder, PresetRegistry.all().stream().map(ArchetypePreset::id));
    }

    private static CompletableFuture<Suggestions> selectableIds(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        String current = manager(context.getSource()).waitingConfig().presetId();
        return CommandSuggestions.suggest(builder, PresetRegistry.all().stream().map(ArchetypePreset::id)
            .filter(id -> !id.equals(current)));
    }

    private static void show(CommandSourceStack source, String id) {
        ArchetypePreset preset = PresetRegistry.get(id);
        var lines = new ArrayList<String>();
        lines.add("Preset: " + preset.id());
        lines.add("Supported player counts: " + preset.countsByPlayerCount().entrySet().stream()
            .sorted(java.util.Map.Entry.comparingByKey())
            .map(entry -> entry.getKey() + "=" + entry.getValue()).toList());
        lines.add("Possible roles (" + preset.possibleRoleIds().size() + "): "
            + preset.possibleRoleIds().stream().sorted().toList());
        CommandOutput.send(source, lines);
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
