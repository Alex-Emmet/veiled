package net.methanium.veiled.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientGameSettingsState;
import net.methanium.veiled.network.payload.ClearAllGameSettingOverridesPayload;
import net.methanium.veiled.network.payload.ApplyGameSettingOverridesPayload;
import net.methanium.veiled.network.view.GameSettingEntryView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class GameSettingsScreen extends Screen {
    private int page;
    private final java.util.Map<String, String> pendingValues = new java.util.HashMap<>();
    private final java.util.Set<String> dirty = new java.util.HashSet<>();
    private final java.util.Set<String> pendingClear = new java.util.HashSet<>();
    public GameSettingsScreen() { super(Component.translatable("screen.veiled.game_settings")); }
    public void refresh() {
        var view = ClientGameSettingsState.view();
        if (view != null) for (var entry : view.settings()) {
            if (pendingClear.contains(entry.id()) && !entry.overridden()) {
                pendingClear.remove(entry.id()); pendingValues.remove(entry.id()); dirty.remove(entry.id());
            } else if (dirty.contains(entry.id()) && entry.overridden()
                    && java.util.Objects.equals(pendingValues.get(entry.id()), entry.inputValue())) dirty.remove(entry.id());
        }
        clearWidgets(); init();
    }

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
            value.setValue(pendingClear.contains(entry.id()) ? "" : pendingValues.getOrDefault(entry.id(), entry.inputValue()));
            value.setResponder(text -> { pendingValues.put(entry.id(), text); dirty.add(entry.id()); pendingClear.remove(entry.id()); });
            addRenderableWidget(value);
            addRenderableWidget(Button.builder(Component.translatable(entry.overridden()
                    ? "screen.veiled.game_settings.set" : "screen.veiled.game_settings.override"),
                button -> { pendingValues.put(entry.id(), value.getValue()); dirty.add(entry.id()); })
                .bounds(width / 2 + 2, y + 18, 72, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.game_settings.use_map_default"),
                button -> { pendingClear.add(entry.id()); dirty.remove(entry.id()); pendingValues.remove(entry.id()); refresh(); })
                .bounds(width / 2 + 78, y + 18, 112, 20).build());
        }
        if (page > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"),
            button -> { page--; refresh(); }).bounds(width / 2 - 150, height - 74, 70, 20).build());
        if (page + 1 < pages) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"),
            button -> { page++; refresh(); }).bounds(width / 2 + 80, height - 74, 70, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.game_settings.clear_all"),
            button -> { ClientPlayNetworking.send(new ClearAllGameSettingOverridesPayload()); pendingValues.clear(); dirty.clear(); pendingClear.clear(); refresh(); })
            .bounds(width / 2 - 150, height - 50, 145, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.game_settings.apply"), button -> applyPendingChanges())
            .bounds(width / 2 + 5, height - 50, 145, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"),
            button -> minecraft.gui.setScreen(null)).bounds(width / 2 + 5, height - 50, 145, 20).build());
    }

    private void applyPendingChanges() {
        var changes = new java.util.ArrayList<ApplyGameSettingOverridesPayload.Change>();
        for (String id : pendingClear) changes.add(new ApplyGameSettingOverridesPayload.Change(id, true, ""));
        for (String id : dirty) if (!pendingClear.contains(id)) changes.add(new ApplyGameSettingOverridesPayload.Change(id, false, pendingValues.get(id)));
        if (!changes.isEmpty()) ClientPlayNetworking.send(new ApplyGameSettingOverridesPayload(java.util.List.copyOf(changes)));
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
        Component status = Component.translatable(view.valid() ? "validation.veiled.configuration.valid" : "validation.veiled.configuration.invalid");
        graphics.text(font, status, width / 2 - 150, height - 91, view.valid() ? 0xFF55FF55 : 0xFFFF5555, false);
        if (!view.valid() && !view.errors().isEmpty()) graphics.text(font,
            Component.literal(view.errors().getFirst()), width / 2 - 150, height - 80, 0xFFFF5555, false);
    }

    private static String snakeCase(String value) {
        return value.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT);
    }
}
