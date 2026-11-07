package net.methanium.veiled.command;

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
import net.methanium.veiled.network.payload.setup.RosterSetupPayload;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class RosterCommands {
    private RosterCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var roster = Commands.literal("roster").requires(CommandAccess::administrator);
        roster.then(Commands.literal("edit").requires(CommandAccess::canConfigureWaitingPlayer)
            .executes(context -> CommandRunner.run(context, "Open roster editor", () -> {
                var source = context.getSource();
                var manager = manager(source);
                var player = source.getPlayerOrException();
                String selectedId = manager.waitingConfig().mapId();
                if (selectedId != null && manager.maps().get(selectedId) != null) ServerPlayNetworking.send(player,
                    new net.methanium.veiled.network.payload.setup.GameSettingsPayload(manager.gameSettingsView(), false));
                else if (selectedId != null) CommandOutput.sendTranslated(source,
                    "command.veiled.maps.selected_unavailable", selectedId);
                ServerPlayNetworking.send(player, new RosterSetupPayload(manager.rosterSetupView(), true));
            })));
        roster.then(Commands.literal("show").executes(context -> {
            var source = context.getSource();
            var gameManager = manager(source);
            var rosterConfig = gameManager.waitingConfig().roster();
            var configuration = rosterConfig.configuration();
            CommandOutput.sendTranslated(source, "command.veiled.roster.heading");
            CommandOutput.sendTranslated(source, "command.veiled.roster.source", rosterConfig.sourcePresetId() == null
                ? net.minecraft.network.chat.Component.translatable("screen.veiled.roster_setup.custom") : rosterConfig.sourcePresetId());
            CommandOutput.sendTranslated(source, "command.veiled.roster.players", gameManager.waitingParticipants().size(), configuration.publicCounts().total());
            var counts = configuration.publicCounts();
            CommandOutput.sendTranslated(source, "command.veiled.roster.counts", counts.villagers(), counts.burdeners(), counts.accomplices(), counts.instigators(), counts.neutrals());
            CommandOutput.sendTranslated(source, "command.veiled.roster.possible", configuration.possibleRoleIds().stream().sorted().toList());
            return 1;
        }));
        roster.then(Commands.literal("counts").requires(CommandAccess::canConfigureWaiting)
            .then(Commands.argument("villagers", IntegerArgumentType.integer(0))
                .then(Commands.argument("burdeners", IntegerArgumentType.integer(0))
                    .then(Commands.argument("accomplices", IntegerArgumentType.integer(0))
                        .then(Commands.argument("instigators", IntegerArgumentType.integer(0))
                            .then(Commands.argument("neutrals", IntegerArgumentType.integer(0))
                            .executes(context -> CommandRunner.run(context, "Set roster counts", () -> {
                                manager(context.getSource()).setRosterCounts(new RosterCounts(
                                    IntegerArgumentType.getInteger(context, "villagers"),
                                    IntegerArgumentType.getInteger(context, "burdeners"),
                                    IntegerArgumentType.getInteger(context, "accomplices"),
                                    IntegerArgumentType.getInteger(context, "instigators"),
                                    IntegerArgumentType.getInteger(context, "neutrals")));
                                CommandOutput.sendTranslated(context.getSource(), "command.veiled.roster.counts_updated");
                            }))))))));
        var roles = Commands.literal("roles");
        roles.executes(context -> {
            var manager = manager(context.getSource());
            RoleRegistry.all().stream().map(RoleDefinition::id).sorted().forEach(id ->
                CommandOutput.sendTranslated(context.getSource(), manager.configuredRoleIds().contains(id)
                    ? "command.veiled.roster.role_enabled" : "command.veiled.roster.role_disabled", id));
            return 1;
        });
        roles.then(roleToggle("enable", true));
        roles.then(roleToggle("disable", false));
        roster.then(roles);
        var preset = Commands.literal("preset");
        preset.then(Commands.literal("list").executes(context -> {
            CommandOutput.sendTranslated(context.getSource(), "command.veiled.roster.presets", PresetRegistry.all().stream()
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
        preset.then(Commands.literal("apply").requires(CommandAccess::canConfigureWaiting).then(apply));
        roster.then(preset);
        root.then(roster);
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> roleToggle(String name, boolean enabled) {
        return Commands.literal(name).requires(CommandAccess::canConfigureWaiting).then(Commands.argument("role", StringArgumentType.word())
            .suggests((context, builder) -> suggestRoles(context, builder, !enabled))
            .executes(context -> CommandRunner.run(context, (enabled ? "Enable" : "Disable") + " roster role", () -> {
                String id = StringArgumentType.getString(context, "role");
                manager(context.getSource()).setRoleEnabled(id, enabled);
                CommandOutput.sendTranslated(context.getSource(), enabled ? "command.veiled.roster.role_enabled" : "command.veiled.roster.role_disabled", id);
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
        CommandOutput.sendTranslated(source, "command.veiled.roster.preset", preset.id());
        CommandOutput.sendTranslated(source, "command.veiled.roster.supported_counts", preset.countsByPlayerCount().entrySet().stream()
            .sorted(java.util.Map.Entry.comparingByKey()).map(entry -> entry.getKey() + "=" + entry.getValue()).toList());
        var roles = net.methanium.veiled.game.ContentCatalog.fromRegistries().possibleRoleIds(preset);
        CommandOutput.sendTranslated(source, "command.veiled.roster.possible_count", roles.size(), roles.stream().sorted().toList());
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
