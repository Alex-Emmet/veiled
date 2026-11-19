package net.methanium.veiled.client.screen.cartography.editor;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.editor.*;

import net.methanium.veiled.client.screen.setup.settings.GameSettingText;

import java.util.List;
import java.util.function.Supplier;
import net.methanium.veiled.client.editor.MapEditorTools;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

final class MapEditorFieldBindings {
    private final MapEditorFields fields;
    private final Supplier<List<MapEditorScreen.Choice>> choices;

    MapEditorFieldBindings(MapEditorFields fields, Supplier<List<MapEditorScreen.Choice>> choices) {
        this.fields = fields;
        this.choices = choices;
    }

    void applyField(String key, MapEditorAction action) {
        if (fields.conflicted(key)) {
            net.methanium.veiled.client.hud.ClientUiState.showError("map_editor_conflict",
                Component.translatable("screen.veiled.map_editor.title"), Component.translatable("screen.veiled.map_editor.conflict"), java.util.List.of());
            return;
        }
        MapEditorTools.send(action);
    }

    void reconcileFields(MapEditorView view) {
        fields.reconcile("name", view.displayName());
        fields.reconcile("area", Double.toString(view.playArea() == null ? 16 : view.playArea().radius()));
        fields.reconcile("minY", Integer.toString(view.verticalBounds() == null ? -10 : view.verticalBounds().minY()));
        fields.reconcile("maxY", Integer.toString(view.verticalBounds() == null ? 10 : view.verticalBounds().maxY()));
        for (var setting : net.methanium.veiled.config.settings.GameSettingCatalog.all())
            fields.reconcile("setting:" + setting.id(), view.gameDefaults().getOrDefault(setting.id(), ""));
        for (var choice : choices.get()) {
            fields.reconcile("radius:" + choice.target(), Double.toString(choice.region() == null ? 1.5 : choice.region().radius()));
            fields.reconcile("tolerance:" + choice.target(), Double.toString(choice.region() == null
                ? net.methanium.veiled.map.model.position.PositionRegion.DEFAULT_VERTICAL_TOLERANCE : choice.region().verticalTolerance()));
        }
    }

    int buildConflicts(int x, int y, net.minecraft.client.gui.Font font,
            java.util.function.Function<Button, Button> add, MapEditorReviewPanel.Label label, Runnable refresh) {
        for (var entry : fields.conflicts().entrySet()) {
            Component explanation = Component.translatable("screen.veiled.map_editor.conflict_values", fieldName(entry.getKey()),
                entry.getValue().localValue(), entry.getValue().serverValue());
            Component conflict = Component.translatable("screen.veiled.map_editor.conflict");
            label.add(conflict, x, y);
            y += font.split(conflict, 300).size() * font.lineHeight;
            label.add(explanation, x, y);
            y += font.split(explanation, 300).size() * font.lineHeight;
            add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.use_server"), ignored -> {
                fields.acceptServer(entry.getKey()); refresh.run();
            }).bounds(x, y, 145, 20).build());
            add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.keep_local"), ignored -> {
                fields.keepLocalAndRebase(entry.getKey()); refresh.run();
            }).bounds(x + 155, y, 145, 20).build());
            y += 28;
        }
        return y;
    }

    Component fieldName(String key) {
        String suffix = switch (key) {
            case "name" -> "display_name";
            case "area" -> "play_area_radius";
            case "minY" -> "minimum_y";
            case "maxY" -> "maximum_y";
            default -> null;
        };
        if (suffix != null) return Component.translatable("screen.veiled.map_editor." + suffix);
        if (key.startsWith("setting:")) return net.methanium.veiled.config.settings.GameSettingCatalog.all().stream()
            .filter(setting -> key.equals("setting:" + setting.id())).findFirst()
            .<Component>map(setting -> Component.translatable(GameSettingText.labelKey(setting))).orElse(Component.literal(key));
        for (var choice : choices.get()) if (key.endsWith(":" + choice.target())) {
            return Component.translatable("screen.veiled.map_editor.conflict_target_field", choice.label(),
                Component.translatable("screen.veiled.map_editor." + (key.startsWith("radius:") ? "radius" : "vertical_tolerance")));
        }
        return Component.literal(key);
    }

}
