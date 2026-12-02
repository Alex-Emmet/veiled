package net.methanium.veiled.client.editor;

import net.methanium.veiled.client.*;

import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.minecraft.network.chat.Component;

public final class MapEditorTargetText {
    private MapEditorTargetText() {}

    public static Component label(EditorTarget target) {
        return switch (target.kind()) {
            case HOUSE -> Component.translatable("screen.veiled.map_editor.house", target.index() + 1);
            case SEAT -> Component.translatable("screen.veiled.map_editor.seat", target.index() + 1);
            case EXECUTION -> Component.translatable("screen.veiled.map_editor.execution", target.index() + 1);
            case DAY_SPAWN -> Component.translatable("screen.veiled.map_editor.day_spawn");
            case MEETING_AREA -> Component.translatable("screen.veiled.map_editor.meeting_area");
        };
    }
}
