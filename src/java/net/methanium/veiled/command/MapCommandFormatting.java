package net.methanium.veiled.command;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.config.GameSettingKey;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PlayerSlot;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.server.VeiledOperationException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

final class MapCommandFormatting {
    private MapCommandFormatting() {}

    static int showDraft(CommandSourceStack source, ServerPlayer player) {
        var status = CommandManagers.require(source).mapAdmin().status(player.getUUID());
        if (status == null) throw new VeiledOperationException("No map edit in progress.");
        MapDefinition draft = status.definition();
        long errors = status.validation().issues().stream()
            .filter(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR).count();
        long warnings = status.validation().issues().stream()
            .filter(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.WARNING).count();
        CommandOutput.send(source, List.of(
            "Draft: " + draft.id() + " (" + draft.displayName() + ")",
            "Template: " + draft.worldTemplateId(),
            "Draft revision: " + status.draftRevision() + ", view revision: " + status.viewRevision(),
            "Dirty: " + status.dirty(),
            "Undo: " + status.canUndo() + ", redo: " + status.canRedo(),
            "Play area: " + (draft.playArea() == null ? "missing" : draft.playArea().radius()),
            "Day: " + regionState(draft.daySpawn()),
            "Meeting area: " + regionState(draft.meetingArea()),
            "Player slots: " + draft.playerSlots().size(),
            "Execution positions: " + draft.executionPositions().size(),
            "Validation: " + errors + " error(s), " + warnings + " warning(s)"));
        return 1;
    }

    static void showSlots(CommandSourceStack source, MapDefinition definition) {
        List<PlayerSlot> slots = definition.playerSlots();
        if (slots.isEmpty()) {
            CommandOutput.send(source, "No player slots have been defined.");
            return;
        }
        for (int index = 0; index < slots.size(); index++) {
            PlayerSlot slot = slots.get(index);
            CommandOutput.send(source, "Slot " + index + " | house: " + formatRegion(slot.house())
                + " | seat: " + formatRegion(slot.meetingSeat()));
        }
    }

    static int showDraftPositions(CommandSourceStack source, ServerPlayer player, String kind) {
        var draft = CommandManagers.require(source).mapAdmin().draft(player.getUUID());
        if (draft == null) throw new VeiledOperationException("No map edit in progress.");
        List<PositionRegion> positions = switch (kind) {
            case "house" -> draft.playerSlots().stream().map(PlayerSlot::house).toList();
            case "seat" -> draft.playerSlots().stream().map(PlayerSlot::meetingSeat).toList();
            case "execution" -> draft.executionPositions();
            default -> throw new IllegalArgumentException("Unknown position kind: " + kind);
        };
        if (positions.isEmpty()) CommandOutput.send(source, kind + " positions: none");
        else {
            List<String> lines = new ArrayList<>();
            for (int index = 0; index < positions.size(); index++) {
                lines.add("#" + index + ": " + regionState(positions.get(index)));
            }
            CommandOutput.send(source, String.join("\n", lines));
        }
        return 1;
    }

    static int showMapInfo(CommandSourceStack source, MapDefinition map) {
        if (map == null) throw new VeiledOperationException("Map not found or no map selected.");
        List<String> lines = new ArrayList<>();
        lines.add("Map: " + map.id());
        lines.add("Display name: " + map.displayName());
        lines.add("World template: " + map.worldTemplateId());
        lines.add("Play area radius: " + (map.playArea() == null ? "missing" : map.playArea().radius()));
        lines.add("Day spawn: " + regionState(map.daySpawn()));
        lines.add("Meeting area: " + regionState(map.meetingArea()));
        lines.add("Player slots: " + map.playerSlots().size());
        lines.add("Execution positions: " + (map.executionPositions() == null ? 0 : map.executionPositions().size()));
        lines.add("Player capacity: " + map.capacity());
        lines.add("Game defaults:");
        lines.addAll(formattedGameConfig(map.gameDefaults()));
        CommandOutput.send(source, String.join("\n", lines));
        return 1;
    }

    static List<String> formattedGameConfig(net.methanium.veiled.config.GameConfig config) {
        return java.util.Arrays.stream(GameSettingKey.values())
            .map(key -> key.id() + "=" + key.format(key.value(config))).toList();
    }

    private static String formatRegion(PositionRegion region) {
        if (region == null) return "missing";
        return String.format(java.util.Locale.ROOT, "%.1f %.1f %.1f r=%.1f",
            region.x(), region.y(), region.z(), region.radius());
    }

    private static String regionState(PositionRegion region) {
        return region == null ? "missing" : "@ "
            + region.x() + ", " + region.y() + ", " + region.z()
            + " radius=" + region.radius();
    }
}
