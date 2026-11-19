package net.methanium.veiled.client.screen.cartography.editor;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.setup.settings.GameSettingText;
import net.methanium.veiled.client.screen.setup.settings.GameSettingWidgetFactory;

import java.util.List;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

final class MapEditorRulesPanel {
    interface Port {
        <T extends AbstractWidget> T add(T widget);
        void label(Component text, int x, int y);
        void applyField(String key, MapEditorAction action);
        String query();
        void searchBox(EditBox box);
        void searchChanged(String value, int cursor);
    }

    private final Font font;
    private final MapEditorFields fields;
    private final Port port;

    MapEditorRulesPanel(Font font, MapEditorFields fields, Port port) {
        this.font = font; this.fields = fields; this.port = port;
    }

    int build(MapEditorView view, int x, int y) {
        port.label(Component.translatable("screen.veiled.map_editor.display_name"), x, y);
        y += 12;
        EditBox displayName = new EditBox(font, x, y, 145, 20, Component.translatable("screen.veiled.map_editor.display_name"));
        displayName.setMaxLength(256);
        fields.bind("name", displayName, view.displayName());
        port.add(displayName);
        port.add(Button.builder(Component.translatable("screen.veiled.map_editor.set_display_name"), button ->
            port.applyField("name", new MapEditorAction.SetDisplayName(displayName.getValue()))).bounds(x + 155, y, 145, 20).build());
        y += 26;
        if (view.kind() == net.methanium.veiled.map.model.MapKind.LOBBY) return y;
        EditBox settingSearch = new EditBox(font, x, y, 300, 20, Component.translatable("screen.veiled.settings.search"));
        settingSearch.setHint(Component.translatable("screen.veiled.settings.search"));
        settingSearch.setValue(port.query());
        port.add(settingSearch);
        port.searchBox(settingSearch);
        settingSearch.setResponder(value -> {
            port.searchChanged(value, settingSearch.getCursorPosition());
        });
        y += 26;
        String normalized = port.query().toLowerCase(java.util.Locale.ROOT);
        for (var setting : net.methanium.veiled.config.settings.GameSettingCatalog.all()) {
            var name = Component.translatable(GameSettingText.labelKey(setting));
            if (!setting.id().toLowerCase(java.util.Locale.ROOT).contains(normalized)
                    && !name.getString().toLowerCase(java.util.Locale.ROOT).contains(normalized)) continue;
            String key = "setting:" + setting.id();
            String saved = view.gameDefaults().getOrDefault(setting.id(), "");
            port.label(name, x, y);
            y += font.split(name, 300).size() * font.lineHeight + 3;
            var editor = GameSettingWidgetFactory.create(setting, fields.value(key, saved), x, y, 180,
                value -> fields.edit(key, value, saved));
            port.add(editor.widget());
            if (editor.widget() instanceof EditBox box) fields.bind(key, box, saved);
            port.add(Button.builder(Component.translatable("screen.veiled.map_editor.set_game_default"), ignored -> {
                if (editor.valid()) port.applyField(key, new MapEditorAction.SetGameDefault(setting.id(), editor.value()));
                else net.methanium.veiled.client.hud.ClientUiState.showError("map_editor_setting", Component.translatable("screen.veiled.map_editor.title"),
                    Component.translatable("screen.veiled.game_settings.invalid_setting_value", name, editor.value()), List.of());
            }).bounds(x + 186, y, 114, 20).build());
            y += 26;
            if (setting.type() == net.methanium.veiled.config.settings.GameSettingType.TICKS) {
                var hint = Component.translatable("screen.veiled.game_settings.duration_hint");
                port.label(hint, x, y);
                y += font.split(hint, 300).size() * font.lineHeight + 5;
            }
        }
        return y;
    }

}
