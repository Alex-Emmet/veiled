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
        return CommandRunner.run(context, "Validate map", () -> {
            GameManager manager = CommandManagers.require(context.getSource());
            String id = StringArgumentType.getString(context, "id");
            MapDefinition map = manager.maps().get(id);
            if (map == null) throw new VeiledOperationException("Unknown map '" + id + "'. Available maps: "
                + manager.maps().all().stream().map(MapDefinition::id).sorted().toList());
            int playerCount = requestedPlayers == null ? 0 : requestedPlayers;
            var report = manager.analyzeMap(map, playerCount).validation();
            if (report.valid()) {
                CommandOutput.send(context.getSource(), requestedPlayers == null
                    ? "Map '" + id + "' definition is valid. Capacity: " + map.capacity() + "."
                    : "Map '" + id + "' is valid for " + playerCount + " players. Capacity: " + map.capacity() + ".");
                return;
            }
            throw new VeiledOperationException(report.issues().stream()
                .map(issue -> "Map '" + id + "': " + issue.diagnostic()).toList());
        });
    }

    static void validateDraft(CommandSourceStack source, ServerPlayer player) {
        var status = CommandManagers.require(source).mapAdmin().status(player.getUUID());
        if (status == null) throw new VeiledOperationException("No map edit in progress.");
        if (status.validation().issues().isEmpty()) {
            CommandOutput.send(source, "Map draft has no validation issues.");
            return;
        }
        for (var issue : status.validation().issues()) {
            CommandOutput.send(source, Component.translatable(issue.translationKey(), issue.arguments().toArray()));
        }
    }
}
