package net.methanium.veiled.command;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.config.PresetRegistry;
import net.methanium.veiled.config.RosterPreset;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.network.payload.RosterSetupPayload;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class RosterCommands {
    private RosterCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var roster = Commands.literal("roster").requires(CommandAccess::administrator);
        roster.then(Commands.literal("edit").requires(CommandAccess::administratorPlayer)
            .executes(context -> CommandRunner.run(context, "Open roster editor", () -> {
                var source = context.getSource();
                var manager = manager(source);
                ServerPlayNetworking.send(source.getPlayerOrException(), new RosterSetupPayload(manager.rosterSetupView(), true));
            })));
        roster.then(Commands.literal("show").executes(context -> {
            var source = context.getSource();
            var gameManager = manager(source);
            var rosterConfig = gameManager.waitingConfig().roster();
            var configuration = rosterConfig.configuration();
            CommandOutput.send(source, "Next match roster configuration");
            CommandOutput.send(source, "Source: " + (rosterConfig.sourcePresetId() == null ? "custom" : "preset " + rosterConfig.sourcePresetId()));
            CommandOutput.send(source, "Players: " + gameManager.waitingParticipants().size()
                + " (configured slots: " + configuration.publicCounts().total() + ")");
            CommandOutput.send(source, "Counts: " + configuration.publicCounts());
            CommandOutput.send(source, "Possible roles: " + configuration.possibleRoleIds().stream().sorted().toList());
            return 1;
        }));
        roster.then(Commands.literal("counts")
            .then(Commands.argument("villagers", IntegerArgumentType.integer(0))
                .then(Commands.argument("burdeners", IntegerArgumentType.integer(0))
                    .then(Commands.argument("accomplices", IntegerArgumentType.integer(0))
                        .then(Commands.argument("instigators", IntegerArgumentType.integer(0))
                            .executes(context -> CommandRunner.run(context, "Set roster counts", () -> {
                                manager(context.getSource()).setRosterCounts(new RosterCounts(
                                    IntegerArgumentType.getInteger(context, "villagers"),
                                    IntegerArgumentType.getInteger(context, "burdeners"),
                                    IntegerArgumentType.getInteger(context, "accomplices"),
                                    IntegerArgumentType.getInteger(context, "instigators")));
                                CommandOutput.send(context.getSource(), "Updated configured roster counts.");
                            })))))));
        var roles = Commands.literal("roles");
        roles.executes(context -> {
            var manager = manager(context.getSource());
            CommandOutput.send(context.getSource(), RoleRegistry.all().stream().map(RoleDefinition::id)
                .map(id -> id + "=" + (manager.configuredRoleIds().contains(id) ? "enabled" : "disabled"))
                .sorted().toList());
            return 1;
        });
        roles.then(roleToggle("enable", true));
        roles.then(roleToggle("disable", false));
        roster.then(roles);
        var preset = Commands.literal("preset");
        preset.then(Commands.literal("list").executes(context -> {
            CommandOutput.send(context.getSource(), "Presets: " + PresetRegistry.all().stream()
                .map(RosterPreset::id).sorted().toList());
            return 1;
        }));
        preset.then(Commands.literal("show").then(Commands.argument("preset", StringArgumentType.word())
            .suggests(RosterCommands::suggestPresetIds)
            .executes(context -> CommandRunner.run(context, "Show roster preset", () ->
                showPreset(context.getSource(), StringArgumentType.getString(context, "preset"))))));
        var apply = Commands.argument("preset", StringArgumentType.word()).suggests(RosterCommands::suggestPresetIds);
        apply.executes(context -> CommandRunner.run(context, "Apply roster preset", () ->
            manager(context.getSource()).applyPreset(StringArgumentType.getString(context, "preset"))));
        apply.then(Commands.argument("players", IntegerArgumentType.integer(1))
            .executes(context -> CommandRunner.run(context, "Apply roster preset", () ->
                manager(context.getSource()).applyPreset(StringArgumentType.getString(context, "preset"),
                    IntegerArgumentType.getInteger(context, "players")))));
        preset.then(Commands.literal("apply").then(apply));
        roster.then(preset);
        root.then(roster);
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> roleToggle(String name, boolean enabled) {
        return Commands.literal(name).then(Commands.argument("role", StringArgumentType.word())
            .suggests((context, builder) -> suggestRoles(context, builder, !enabled))
            .executes(context -> CommandRunner.run(context, (enabled ? "Enable" : "Disable") + " roster role", () -> {
                String id = StringArgumentType.getString(context, "role");
                manager(context.getSource()).setRoleEnabled(id, enabled);
                CommandOutput.send(context.getSource(), (enabled ? "Enabled" : "Disabled") + " role '" + id + "'.");
            })));
    }

    private static CompletableFuture<Suggestions> suggestRoles(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder, boolean enabled) {
        var configured = manager(context.getSource()).configuredRoleIds();
        return CommandSuggestions.suggest(builder, RoleRegistry.all().stream().map(RoleDefinition::id)
            .filter(id -> configured.contains(id) == enabled));
    }

    private static CompletableFuture<Suggestions> suggestPresetIds(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        return CommandSuggestions.suggest(builder, PresetRegistry.all().stream().map(RosterPreset::id));
    }

    private static void showPreset(CommandSourceStack source, String id) {
        RosterPreset preset = PresetRegistry.get(id);
        var lines = new ArrayList<String>();
        lines.add("Preset: " + preset.id());
        lines.add("Supported player counts: " + preset.countsByPlayerCount().entrySet().stream()
            .sorted(java.util.Map.Entry.comparingByKey()).map(entry -> entry.getKey() + "=" + entry.getValue()).toList());
        var roles = net.methanium.veiled.game.ContentCatalog.fromRegistries().possibleRoleIds(preset);
        lines.add("Possible roles (" + roles.size() + "): " + roles.stream().sorted().toList());
        CommandOutput.send(source, lines);
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
