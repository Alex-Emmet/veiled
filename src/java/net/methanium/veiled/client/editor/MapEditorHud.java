package net.methanium.veiled.client.editor;

import net.methanium.veiled.client.*;

import java.util.ArrayList;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public final class MapEditorHud {
    private MapEditorHud() {}

    public static void register() {
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, Veiled.id("editor_hud"), (graphics, delta) -> {
            var minecraft = Minecraft.getInstance();
            var view = ClientMapEditorState.view();
            if (view == null || minecraft.level == null || !minecraft.level.dimension().identifier().toString().equals(view.levelId())) return;
            var lines = new ArrayList<Component>();
            if (ClientMapEditorState.capturedRegionId() != null) {
                lines.add(Component.literal(ClientMapEditorState.capturedRegionName()));
                lines.add(Component.translatable("screen.veiled.cartography.first_captured"));
                lines.add(Component.translatable("screen.veiled.cartography.move_corner"));
            }
            lines.add(Component.translatable("hud.veiled.map_editor.revision", view.mapId(), view.draftRevision(),
                Component.translatable(view.dirty() ? "hud.veiled.map_editor.unsaved" : "hud.veiled.map_editor.saved")));
            var sourceRevisions = EditorSavePresentation.sourceRevisions(view.pathSource());
            if (sourceRevisions != null) lines.add(sourceRevisions);
            var progress = EditorSavePresentation.text(ClientMapEditorState.saveProgress());
            if (progress != null) lines.add(progress);
            lines.add(Component.translatable("hud.veiled.map_editor.object_counts", view.slots().size(), view.executionPositions().size()));
            if (view.verticalBounds() != null) lines.add(Component.translatable("hud.veiled.map_editor.vertical_bounds",
                view.verticalBounds().minY(), view.verticalBounds().maxY()));
            lines.add(Component.translatable("hud.veiled.map_editor.issue_counts",
                view.issues().stream().filter(issue -> issue.severity() == IssueSeverity.ERROR).count(),
                view.issues().stream().filter(issue -> issue.severity() == IssueSeverity.WARNING).count()));
            lines.add(Component.translatable(view.pathSource().windowed() ? "hud.veiled.map_editor.draft_history" : "hud.veiled.map_editor.history",
                Component.translatable(view.canUndo() ? "hud.veiled.map_editor.available" : "hud.veiled.map_editor.unavailable"),
                Component.translatable(view.canRedo() ? "hud.veiled.map_editor.available" : "hud.veiled.map_editor.unavailable")));
            var focus = MapEditorMarkers.focused(minecraft, view);
            if (focus != null) {
                var region = focus.region();
                lines.add(Component.translatable("hud.veiled.map_editor.region", MapEditorTargetText.label(focus.target()),
                    number(region.x()), number(region.y()), number(region.z()), number(region.radius()), number(region.yaw()), number(region.pitch())));
                if (focus.kind() == EditorMarkerKind.HOUSE || focus.kind() == EditorMarkerKind.SEAT || focus.kind() == EditorMarkerKind.EXECUTION) {
                    lines.add(Component.translatable("hud.veiled.map_editor.vertical_tolerance", number(region.verticalTolerance())));
                }
                if (ClientMapEditorState.overlay("issues")) view.issues().stream()
                    .filter(issue -> issue.path().equals(focus.path()) || issue.path().startsWith(focus.path() + "."))
                    .forEach(issue -> lines.add(MapEditorIssueText.message(issue)));
            }
            var selected = ClientMapEditorState.selectedTarget();
            lines.add(selected == null ? Component.translatable("hud.veiled.map_editor.no_selection")
                : Component.translatable("hud.veiled.map_editor.editing", MapEditorTargetText.label(selected)));
            boolean paths = net.methanium.veiled.client.editor.navigation.PathEditorTool.enabled();
            lines.add(Component.translatable(paths ? "hud.veiled.map_editor.disable_paths_hint" : "hud.veiled.map_editor.enable_paths_hint",
                VeiledKeyMappings.pointingKeyLabel()));
            if (MapEditorTools.teleportBound()) lines.add(Component.translatable("hud.veiled.map_editor.teleport_hint", MapEditorTools.teleportKeyLabel()));
            if (paths) lines.add(net.methanium.veiled.client.editor.navigation.PathEditorTool.hint(minecraft));
            int y = 8;
            for (Component line : lines) {
                for (var part : minecraft.font.split(line, Math.max(1, Math.min(480, graphics.guiWidth() - 20)))) {
                    graphics.fill(5, y - 2, 11 + minecraft.font.width(part), y + 10, 0xA0000000);
                    graphics.text(minecraft.font, part, 8, y, 0xFFFFFFFF, true);
                    y += 13;
                }
            }
        });
    }

    private static String number(double value) { return String.format(java.util.Locale.ROOT, "%.1f", value); }
}
