package net.methanium.veiled.command;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.VeiledOperationException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;

final class MapCommandValidation {
    private MapCommandValidation() {}

    static int validateMap(CommandContext<CommandSourceStack> context, Integer requestedPlayers) {
        GameManager manager = CommandManagers.require(context.getSource());
        String id = StringArgumentType.getString(context, "id");
        MapDefinition map = manager.maps().get(id);
        if (map == null) {
            context.getSource().sendFailure(Component.translatable("command.veiled.maps.unknown", id,
                manager.maps().all().stream().map(MapDefinition::id).sorted().toList()));
            return 0;
        }
        int playerCount = requestedPlayers == null ? 0 : requestedPlayers;
        var report = manager.analyzeMap(map, playerCount).validation();
        if (report.valid()) {
            if (requestedPlayers == null) CommandOutput.sendTranslated(context.getSource(), "command.veiled.maps.valid", id, map.capacity());
            else CommandOutput.sendTranslated(context.getSource(), "command.veiled.maps.valid_players", id, playerCount, map.capacity());
            return 1;
        }
        report.issues().forEach(issue -> context.getSource().sendFailure(
            Component.translatable(issue.translationKey(), issue.arguments().toArray())));
        return 0;
    }

    static void validateDraft(CommandSourceStack source, ServerPlayer player) {
        var status = CommandManagers.require(source).mapAdmin().status(player.getUUID());
        if (status == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        if (status.validation().issues().isEmpty()) {
            CommandOutput.sendTranslated(source, "command.veiled.maps.draft_valid");
            return;
        }
        for (var issue : status.validation().issues()) {
            CommandOutput.send(source, Component.translatable(issue.translationKey(), issue.arguments().toArray()));
        }
    }
}
