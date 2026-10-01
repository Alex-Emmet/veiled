package net.methanium.veiled.client;

import java.util.ArrayList;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.minecraft.client.Minecraft;

public final class MapEditorHud {
    private MapEditorHud() {}

    public static void register() {
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, Veiled.id("editor_hud"), (graphics, delta) -> {
            var minecraft = Minecraft.getInstance();
            var view = ClientMapEditorState.view();
            if (view == null || minecraft.level == null || !minecraft.level.dimension().identifier().toString().equals(view.levelId())) return;
            var lines = new ArrayList<String>();
            lines.add(view.mapId() + " | draft " + view.draftRevision() + (view.dirty() ? " | unsaved" : " | saved"));
            lines.add(view.slots().size() + " slots | " + view.executionPositions().size() + " execution positions");
            lines.add(view.issues().stream().filter(issue -> issue.severity() == IssueSeverity.ERROR).count() + " errors | "
                + view.issues().stream().filter(issue -> issue.severity() == IssueSeverity.WARNING).count() + " warnings");
            lines.add("Undo " + (view.canUndo() ? "available" : "unavailable") + " | Redo " + (view.canRedo() ? "available" : "unavailable"));
            var focus = MapEditorMarkers.focused(minecraft, view);
            if (focus != null) {
                var region = focus.region();
                lines.add(focus.label() + String.format(java.util.Locale.ROOT, " | x %.1f y %.1f z %.1f | r %.1f | yaw %.0f pitch %.0f",
                    region.x(), region.y(), region.z(), region.radius(), region.yaw(), region.pitch()));
                if (focus.kind() == EditorMarkerKind.HOUSE || focus.kind() == EditorMarkerKind.SEAT || focus.kind() == EditorMarkerKind.EXECUTION) {
                    lines.add("Vertical tolerance ±" + region.verticalTolerance() + " blocks");
                }
                if (ClientMapEditorState.overlay("issues")) view.issues().stream()
                    .filter(issue -> issue.path().equals(focus.path()) || issue.path().startsWith(focus.path() + "."))
                    .forEach(issue -> lines.add(issue.category() + " " + issue.severity() + ": " + issue.message()));
            }
            var selected = ClientMapEditorState.selectedTarget();
            lines.add("Selected: " + (selected == null ? "none" : selected.validationPath()));
            lines.add("Pointing: " + (ClientMapEditorState.pointing() ? "on" : "off"));
            lines.add(ClientMapEditorState.pointing()
                ? "N: stop pointing | right-click: define selected target"
                : "N: pointing mode | right-click: normal interaction");
            int y = 8;
            for (String line : lines) {
                for (var part : minecraft.font.split(net.minecraft.network.chat.Component.literal(line), Math.min(480, graphics.guiWidth() - 20))) {
                    graphics.fill(5, y - 2, 11 + minecraft.font.width(part), y + 10, 0xA0000000);
                    graphics.text(minecraft.font, part, 8, y, 0xFFFFFFFF, true);
                    y += 13;
                }
            }
        });
    }
}
