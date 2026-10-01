package net.methanium.veiled.command;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.map.EditorMarker;
import net.methanium.veiled.network.payload.MapEditorOverlayPayload;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class MapMarkerCommands {
    private MapMarkerCommands() {}

    static void addTo(LiteralArgumentBuilder<CommandSourceStack> root) {
        for (String operation : java.util.List.of("goto", "move", "resize", "rotate", "select")) {
            var branch = Commands.literal(operation).requires(CommandAvailability.capability(CommandCapability.USE_EDITOR));
            if (operation.equals("select")) branch.then(Commands.literal("none").executes(context -> CommandRunner.run(context,
                "Deselect marker", () -> CommandManagers.require(context.getSource()).mapAdmin().deselect(context.getSource().getPlayerOrException()))));
            for (String kind : java.util.List.of("day", "meeting", "house", "seat", "execution")) {
                var marker = Commands.literal(kind);
                boolean indexed = !kind.equals("day") && !kind.equals("meeting");
                if (indexed) {
                    var index = Commands.argument("index", IntegerArgumentType.integer(0));
                    index.suggests((context, builder) -> {
                        if (kind.equals("execution")) return MapCommandSuggestions.executionIndices(context, builder);
                        if (operation.equals("select")) return MapCommandSuggestions.slotIndices(context, builder);
                        return kind.equals("house") ? MapCommandSuggestions.slotsWithHouse(context, builder)
                            : MapCommandSuggestions.slotsWithSeat(context, builder);
                    });
                    arguments(index, operation, kind, true);
                    marker.then(index);
                } else arguments(marker, operation, kind, false);
                branch.then(marker);
            }
            root.then(branch);
        }
        var slot = Commands.literal("slot").requires(CommandAvailability.capability(CommandCapability.USE_EDITOR));
        slot.then(Commands.literal("swap").then(Commands.argument("first", IntegerArgumentType.integer(0))
            .then(Commands.argument("second", IntegerArgumentType.integer(0)).executes(context -> CommandRunner.run(context, "Swap slots", () ->
                CommandManagers.require(context.getSource()).mapAdmin().swapSlots(context.getSource().getPlayerOrException(),
                    IntegerArgumentType.getInteger(context, "first"), IntegerArgumentType.getInteger(context, "second")))))));
        slot.then(Commands.literal("insert").then(Commands.argument("index", IntegerArgumentType.integer(0))
            .executes(context -> CommandRunner.run(context, "Insert slot", () -> CommandManagers.require(context.getSource())
                .mapAdmin().insertSlot(context.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(context, "index"))))));
        root.then(slot);
        root.then(Commands.literal("place").requires(CommandAvailability.capability(CommandCapability.USE_EDITOR))
            .executes(context -> CommandRunner.run(context, "Place selected marker", () -> CommandManagers.require(context.getSource())
                .mapAdmin().placeSelected(context.getSource().getPlayerOrException()))));
        root.then(Commands.literal("nearest").requires(CommandAvailability.capability(CommandCapability.USE_EDITOR)).executes(context ->
            CommandRunner.run(context, "Find nearest marker", () -> {
                var source = context.getSource();
                var player = source.getPlayerOrException();
                var admin = CommandManagers.require(source).mapAdmin();
                var draft = admin.draft(player.getUUID());
                var marker = EditorMarker.all(draft).stream().filter(value -> value.get(draft) != null)
                    .min(java.util.Comparator.comparingDouble(value -> {
                        var region = value.get(draft);
                        return player.distanceToSqr(region.x(), region.y(), region.z());
                    })).orElseThrow(() -> new IllegalArgumentException("No markers have been placed."));
                var region = marker.get(draft);
                CommandOutput.send(source, marker.path() + String.format(java.util.Locale.ROOT,
                    " | x %.2f y %.2f z %.2f | radius %.2f | yaw %.1f pitch %.1f",
                    region.x(), region.y(), region.z(), region.radius(), region.yaw(), region.pitch()));
                admin.validateDraftReport(player).issues().stream().filter(issue -> issue.path().startsWith(marker.path()))
                    .forEach(issue -> CommandOutput.send(source, issue.severity() + ": " + issue.message()));
            })));
        var overlay = Commands.literal("overlay").requires(CommandAvailability.capability(CommandCapability.USE_EDITOR));
        for (String name : java.util.List.of("houses", "seats", "execution", "day", "meeting", "play-area", "issues", "order", "pairing")) {
            overlay.then(Commands.literal(name).then(Commands.argument("enabled", BoolArgumentType.bool()).executes(context ->
                CommandRunner.run(context, "Set editor overlay", () -> {
                    var source = context.getSource();
                    var player = source.getPlayerOrException();
                    var status = CommandManagers.require(source).mapAdmin().status(player.getUUID());
                    ServerPlayNetworking.send(player, new MapEditorOverlayPayload(status.sessionId(), name, BoolArgumentType.getBool(context, "enabled")));
                }))));
        }
        root.then(overlay);
    }

    private static <T extends com.mojang.brigadier.builder.ArgumentBuilder<CommandSourceStack, T>> void arguments(
            T branch, String operation, String kind, boolean indexed) {
        if (operation.equals("resize")) {
            branch.then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1)).executes(context -> execute(context, operation, kind, indexed)));
        } else if (operation.equals("rotate")) {
            branch.then(Commands.argument("yaw", FloatArgumentType.floatArg()).then(Commands.argument("pitch", FloatArgumentType.floatArg(-90, 90))
                .executes(context -> execute(context, operation, kind, indexed))));
        } else branch.executes(context -> execute(context, operation, kind, indexed));
    }

    private static int execute(CommandContext<CommandSourceStack> context, String operation, String kind, boolean indexed) {
        return CommandRunner.run(context, "Edit marker", () -> {
            var player = context.getSource().getPlayerOrException();
            var admin = CommandManagers.require(context.getSource()).mapAdmin();
            var marker = new EditorMarker(kind, indexed ? IntegerArgumentType.getInteger(context, "index") : 0);
            switch (operation) {
                case "goto" -> admin.gotoMarker(player, marker);
                case "move" -> admin.moveMarker(player, marker);
                case "resize" -> admin.resize(player, marker, DoubleArgumentType.getDouble(context, "radius"));
                case "rotate" -> admin.rotate(player, marker, FloatArgumentType.getFloat(context, "yaw"), FloatArgumentType.getFloat(context, "pitch"));
                case "select" -> admin.select(player, marker);
                default -> throw new IllegalArgumentException("Unknown marker operation");
            }
            CommandOutput.send(context.getSource(), marker.path() + " " + operation + " complete.");
        });
    }
}
