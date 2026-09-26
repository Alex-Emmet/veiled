package net.methanium.veiled.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientGameSettingsState;
import net.methanium.veiled.network.payload.ClearAllGameSettingOverridesPayload;
import net.methanium.veiled.network.payload.ClearGameSettingOverridePayload;
import net.methanium.veiled.network.payload.SetGameSettingOverridePayload;
import net.methanium.veiled.network.view.GameSettingEntryView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class GameSettingsScreen extends Screen {
    private int page;
    public GameSettingsScreen() { super(Component.translatable("screen.veiled.game_settings")); }
    public void refresh() { clearWidgets(); init(); }

    @Override protected void init() {
        var view = ClientGameSettingsState.view();
        if (view == null) return;
        int perPage = Math.max(1, (height - 130) / 46);
        int pages = Math.max(1, (view.settings().size() + perPage - 1) / perPage);
        page = Math.max(0, Math.min(page, pages - 1));
        int start = page * perPage;
        for (int i = start; i < Math.min(view.settings().size(), start + perPage); i++) {
            GameSettingEntryView entry = view.settings().get(i);
            int row = i - start, y = 52 + row * 46;
            EditBox value = new EditBox(font, width / 2 - 150, y + 18, 145, 20, Component.empty());
            value.setMaxLength(64);
            addRenderableWidget(value);
            addRenderableWidget(Button.builder(Component.translatable(entry.overridden()
                    ? "screen.veiled.game_settings.set" : "screen.veiled.game_settings.override"),
                button -> ClientPlayNetworking.send(new SetGameSettingOverridePayload(entry.id(), value.getValue())))
                .bounds(width / 2 + 2, y + 18, 72, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.game_settings.use_map_default"),
                button -> ClientPlayNetworking.send(new ClearGameSettingOverridePayload(entry.id())))
                .bounds(width / 2 + 78, y + 18, 112, 20).build());
        }
        if (page > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"),
            button -> { page--; refresh(); }).bounds(width / 2 - 150, height - 74, 70, 20).build());
        if (page + 1 < pages) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"),
            button -> { page++; refresh(); }).bounds(width / 2 + 80, height - 74, 70, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.game_settings.clear_all"),
            button -> ClientPlayNetworking.send(new ClearAllGameSettingOverridesPayload()))
            .bounds(width / 2 - 150, height - 50, 145, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"),
            button -> minecraft.gui.setScreen(null)).bounds(width / 2 + 5, height - 50, 145, 20).build());
    }

    @Override public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics,
            int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        var view = ClientGameSettingsState.view(); if (view == null) return;
        graphics.text(font, Component.translatable("screen.veiled.game_settings.map", view.mapId()),
            width / 2 - 150, 28, 0xFFFFFFFF, false);
        int perPage = Math.max(1, (height - 130) / 46), start = page * perPage;
        for (int i = start; i < Math.min(view.settings().size(), start + perPage); i++) {
            var entry = view.settings().get(i); int y = 52 + (i - start) * 46;
            graphics.text(font, Component.translatable("setting.veiled." + snakeCase(entry.id())), width / 2 - 150, y, 0xFFFFFFFF, false);
            graphics.text(font, Component.translatable("screen.veiled.game_settings.map_default", entry.mapDefault()),
                width / 2 - 150, y + 34, 0xFFAAAAAA, false);
            graphics.text(font, Component.translatable("screen.veiled.game_settings.effective", entry.effectiveValue()),
                width / 2 + 12, y + 34, 0xFFAAAAAA, false);
        }
        Component status = Component.translatable(view.valid() ? "screen.veiled.game_settings.valid" : "screen.veiled.game_settings.invalid");
        graphics.text(font, status, width / 2 - 150, height - 91, view.valid() ? 0xFF55FF55 : 0xFFFF5555, false);
        if (!view.valid() && !view.errors().isEmpty()) graphics.text(font,
            Component.literal(view.errors().getFirst()), width / 2 - 150, height - 80, 0xFFFF5555, false);
    }

    private static String snakeCase(String value) {
        return value.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT);
    }
}
