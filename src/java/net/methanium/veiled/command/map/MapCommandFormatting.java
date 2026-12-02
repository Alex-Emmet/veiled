package net.methanium.veiled.command.map;

import net.methanium.veiled.command.*;

import net.methanium.veiled.server.runtime.*;

import java.util.List;

import net.methanium.veiled.config.settings.GameSettingKey;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

final class MapCommandFormatting {
    private MapCommandFormatting() {}

    static int showDraft(CommandSourceStack source, ServerPlayer player) {
        var status = CommandManagers.require(source).mapAdmin().status(player.getUUID());
        if (status == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        MapDefinition draft = status.definition();
        long errors = status.validation().issues().stream()
            .filter(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR).count();
        long warnings = status.validation().issues().stream()
            .filter(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.WARNING).count();
        CommandOutput.sendTranslated(source, "command.veiled.maps.draft", draft.id(), draft.displayName());
        CommandOutput.sendTranslated(source, "command.veiled.maps.template", draft.worldTemplateId());
        CommandOutput.sendTranslated(source, "command.veiled.maps.revisions", status.draftRevision(), status.viewRevision());
        CommandOutput.sendTranslated(source, "command.veiled.maps.edit_state", status.dirty(), status.canUndo(), status.canRedo());
        if (status.nativeSource() != null) {
            if (status.publishedSource() != null && status.nativeSource().mapId().equals(status.publishedSource().mapId())) {
                CommandOutput.sendTranslated(source, "hud.veiled.map_editor.source_revisions",
                    status.nativeSource().ordinal(), status.publishedSource().ordinal());
            } else {
                CommandOutput.sendTranslated(source, "hud.veiled.map_editor.unpublished_source_revision", status.nativeSource().ordinal());
            }
        }
        CommandOutput.sendTranslated(source, "command.veiled.maps.play_area", draft.playArea() == null
            ? Component.translatable("command.veiled.maps.missing") : draft.playArea().radius());
        CommandOutput.sendTranslated(source, "command.veiled.maps.day_position", regionState(draft.daySpawn()));
        CommandOutput.sendTranslated(source, "command.veiled.maps.meeting_position", regionState(draft.meetingArea()));
        CommandOutput.sendTranslated(source, "command.veiled.maps.slot_count", draft.playerSlots().size());
        CommandOutput.sendTranslated(source, "command.veiled.maps.execution_count", draft.executionPositions().size());
        CommandOutput.sendTranslated(source, "command.veiled.maps.validation", errors, warnings);
        return 1;
    }

    static void showSlots(CommandSourceStack source, MapDefinition definition) {
        List<PlayerSlot> slots = definition.playerSlots();
        if (slots.isEmpty()) {
            CommandOutput.sendTranslated(source, "command.veiled.maps.no_slots");
            return;
        }
        for (int index = 0; index < slots.size(); index++) {
            PlayerSlot slot = slots.get(index);
            CommandOutput.sendTranslated(source, "command.veiled.maps.slot", index, regionState(slot.house()), regionState(slot.meetingSeat()));
        }
    }

    static int showDraftPositions(CommandSourceStack source, ServerPlayer player, String kind) {
        var draft = MapCommandValidation.requireDraft(source, player);
        List<PositionRegion> positions = switch (kind) {
            case "house" -> draft.playerSlots().stream().map(PlayerSlot::house).toList();
            case "seat" -> draft.playerSlots().stream().map(PlayerSlot::meetingSeat).toList();
            case "execution" -> draft.executionPositions();
            default -> throw new IllegalArgumentException("Unknown position kind: " + kind);
        };
        if (positions.isEmpty()) CommandOutput.sendTranslated(source, "command.veiled.maps.no_positions",
            Component.translatable("command.veiled.maps." + kind));
        else {
            for (int index = 0; index < positions.size(); index++) {
                CommandOutput.sendTranslated(source, "command.veiled.maps.indexed_position", index, regionState(positions.get(index)));
            }
        }
        return 1;
    }

    static int showMapInfo(CommandSourceStack source, MapDefinition map) {
        if (map == null) throw VeiledOperationException.translated("error.veiled.map.not_found");
        CommandOutput.sendTranslated(source, "command.veiled.maps.draft", map.id(), map.displayName());
        CommandOutput.sendTranslated(source, "command.veiled.maps.template", map.worldTemplateId());
        CommandOutput.sendTranslated(source, "command.veiled.maps.play_area", map.playArea() == null
            ? Component.translatable("command.veiled.maps.missing") : map.playArea().radius());
        CommandOutput.sendTranslated(source, "command.veiled.maps.day_position", regionState(map.daySpawn()));
        CommandOutput.sendTranslated(source, "command.veiled.maps.meeting_position", regionState(map.meetingArea()));
        CommandOutput.sendTranslated(source, "command.veiled.maps.slot_count", map.playerSlots().size());
        CommandOutput.sendTranslated(source, "command.veiled.maps.execution_count", map.executionPositions() == null ? 0 : map.executionPositions().size());
        CommandOutput.sendTranslated(source, "command.veiled.maps.capacity", map.capacity());
        CommandOutput.sendTranslated(source, "command.veiled.maps.game_defaults");
        CommandOutput.send(source, formattedGameConfig(map.gameDefaults()));
        return 1;
    }

    static List<String> formattedGameConfig(net.methanium.veiled.config.model.GameConfig config) {
        return net.methanium.veiled.config.settings.GameSettingCatalog.all().stream()
            .map(key -> key.id() + "=" + key.format(key.configuredValue(config))).toList();
    }

    private static Component regionState(PositionRegion region) {
        return region == null ? Component.translatable("command.veiled.maps.missing")
            : Component.translatable("command.veiled.maps.region", region.x(), region.y(), region.z(), region.radius());
    }
}
