package net.methanium.veiled.command;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.methanium.veiled.map.EditorTarget;
import net.methanium.veiled.map.EditorTargetKind;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class MapMarkerCommands {
    private MapMarkerCommands() {}

    static void addTo(LiteralArgumentBuilder<CommandSourceStack> root) {
        for (String operation : java.util.List.of("goto", "move", "resize", "rotate")) {
            var branch = Commands.literal(operation).requires(operation.equals("goto")
                ? CommandAccess::canInspectEditor : CommandAccess::canModifyEditor);
            for (String kind : java.util.List.of("day", "meeting", "house", "seat", "execution")) {
                var marker = Commands.literal(kind);
                boolean indexed = !kind.equals("day") && !kind.equals("meeting");
                if (indexed) {
                    var index = Commands.argument("index", IntegerArgumentType.integer(0));
                    index.suggests((context, builder) -> {
                        if (kind.equals("execution")) return MapCommandSuggestions.executionIndices(context, builder);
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
        root.then(Commands.literal("nearest").requires(CommandAccess::canInspectEditor).executes(context ->
            CommandRunner.run(context, "Find nearest marker", () -> {
                var source = context.getSource();
                var player = source.getPlayerOrException();
                var admin = CommandManagers.require(source).mapAdmin();
                var draft = admin.draft(player.getUUID());
                var targets = new java.util.ArrayList<EditorTarget>();
                targets.add(EditorTarget.daySpawn());
                targets.add(EditorTarget.meetingArea());
                for (int i = 0; i < draft.playerSlots().size(); i++) {
                    targets.add(new EditorTarget(EditorTargetKind.HOUSE, i));
                    targets.add(new EditorTarget(EditorTargetKind.SEAT, i));
                }
                for (int i = 0; i < draft.executionPositions().size(); i++) targets.add(new EditorTarget(EditorTargetKind.EXECUTION, i));
                var marker = targets.stream().filter(value -> targetRegion(draft, value) != null)
                    .min(java.util.Comparator.comparingDouble(value -> {
                        var region = targetRegion(draft, value);
                        return player.distanceToSqr(region.x(), region.y(), region.z());
                    })).orElseThrow(() -> new IllegalArgumentException("No markers have been placed."));
                var region = targetRegion(draft, marker);
                CommandOutput.sendTranslated(source, "command.veiled.maps.marker_details", marker.validationPath(),
                    region.x(), region.y(), region.z(), region.radius(), region.yaw(), region.pitch());
                admin.validateDraftReport(player).issues().stream().filter(issue -> issue.path().startsWith(marker.validationPath()))
                    .forEach(issue -> CommandOutput.send(source, net.minecraft.network.chat.Component.translatable(
                        issue.translationKey(), issue.arguments().toArray())));
            })));
    }

    private static net.methanium.veiled.map.PositionRegion targetRegion(
            net.methanium.veiled.map.MapDraft draft, EditorTarget target) {
        return switch (target.kind()) {
            case DAY_SPAWN -> draft.daySpawn();
            case MEETING_AREA -> draft.meetingArea();
            case HOUSE -> draft.playerSlots().get(target.index()).house();
            case SEAT -> draft.playerSlots().get(target.index()).meetingSeat();
            case EXECUTION -> draft.executionPositions().get(target.index());
        };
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
            int index = indexed ? IntegerArgumentType.getInteger(context, "index") : 0;
            var target = switch (kind) {
                case "day" -> EditorTarget.daySpawn();
                case "meeting" -> EditorTarget.meetingArea();
                case "house" -> new EditorTarget(EditorTargetKind.HOUSE, index);
                case "seat" -> new EditorTarget(EditorTargetKind.SEAT, index);
                case "execution" -> new EditorTarget(EditorTargetKind.EXECUTION, index);
                default -> throw new IllegalArgumentException("Unknown editor target");
            };
            switch (operation) {
                case "goto" -> admin.gotoMarker(player, target);
                case "move" -> admin.moveMarker(player, target);
                case "resize" -> admin.resize(player, target, DoubleArgumentType.getDouble(context, "radius"));
                case "rotate" -> admin.rotate(player, target, FloatArgumentType.getFloat(context, "yaw"), FloatArgumentType.getFloat(context, "pitch"));
                default -> throw new IllegalArgumentException("Unknown marker operation");
            }
            CommandOutput.sendTranslated(context.getSource(), "command.veiled.maps.marker_complete", target.validationPath());
        });
    }
}
