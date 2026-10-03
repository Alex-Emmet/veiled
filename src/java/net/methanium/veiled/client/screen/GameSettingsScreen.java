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
import net.methanium.veiled.config.GameSettingKey;
import net.minecraft.client.gui.components.Tooltip;

public final class GameSettingsScreen extends Screen {
    private int page;
    private Button apply;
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
        int perPage = Math.max(1, (height - 150) / 70);
        int pages = Math.max(1, (view.settings().size() + perPage - 1) / perPage);
        page = Math.max(0, Math.min(page, pages - 1));
        int start = page * perPage;
        for (int i = start; i < Math.min(view.settings().size(), start + perPage); i++) {
            GameSettingEntryView entry = view.settings().get(i);
            int row = i - start, y = 52 + row * 70;
            EditBox value = new EditBox(font, width / 2 - 150, y + 18, 145, 20, Component.empty());
            value.setMaxLength(64);
            value.setValue(pendingClear.contains(entry.id()) ? "" : pendingValues.getOrDefault(entry.id(), entry.inputValue()));
            value.setResponder(text -> {
                pendingValues.put(entry.id(), text); dirty.add(entry.id()); pendingClear.remove(entry.id());
                updateApply();
            });
            if (GameSettingKey.require(entry.id()).type() == GameSettingKey.SettingType.TICKS)
                value.setTooltip(Tooltip.create(Component.translatable("screen.veiled.game_settings.duration_hint")));
            addRenderableWidget(value);
            addRenderableWidget(Button.builder(Component.translatable(entry.overridden()
                    ? "screen.veiled.game_settings.set" : "screen.veiled.game_settings.override"),
                button -> { pendingValues.put(entry.id(), value.getValue()); dirty.add(entry.id()); updateApply(); })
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
            .bounds(width / 2 - 150, height - 50, 96, 20).build());
        apply = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.game_settings.apply"), button -> applyPendingChanges())
            .bounds(width / 2 - 48, height - 50, 96, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"),
            button -> minecraft.gui.setScreen(null)).bounds(width / 2 + 54, height - 50, 96, 20).build());
        updateApply();
    }

    private static boolean validInput(String id, String value) {
        try {
            Object parsed = GameSettingKey.require(id).parse(value);
            return !(parsed instanceof Double number) || Double.isFinite(number);
        } catch (RuntimeException ignored) { return false; }
    }

    private void updateApply() {
        if (apply == null) return;
        apply.active = dirty.stream().allMatch(id -> validInput(id, pendingValues.get(id)));
        apply.setTooltip(apply.active ? null : Tooltip.create(Component.translatable("screen.veiled.game_settings.invalid_value")));
    }

    private void applyPendingChanges() {
        if (dirty.stream().anyMatch(id -> !validInput(id, pendingValues.get(id)))) return;
        var changes = new java.util.ArrayList<ApplyGameSettingOverridesPayload.Change>();
        for (String id : pendingClear) changes.add(new ApplyGameSettingOverridesPayload.Change(id, true, ""));
        for (String id : dirty) if (!pendingClear.contains(id)) changes.add(new ApplyGameSettingOverridesPayload.Change(id, false, pendingValues.get(id)));
        if (!changes.isEmpty()) ClientPlayNetworking.send(new ApplyGameSettingOverridesPayload(java.util.List.copyOf(changes)));
    }

    @Override public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics,
            int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        VeiledScreenText.title(graphics, font, title, width);
        var view = ClientGameSettingsState.view(); if (view == null) return;
        graphics.text(font, Component.translatable("screen.veiled.game_settings.map", view.mapId()),
            width / 2 - 150, 28, 0xFFFFFFFF, false);
        int perPage = Math.max(1, (height - 150) / 70), start = page * perPage;
        for (int i = start; i < Math.min(view.settings().size(), start + perPage); i++) {
            var entry = view.settings().get(i); int y = 52 + (i - start) * 70;
            graphics.text(font, Component.translatable("setting.veiled." + snakeCase(entry.id())), width / 2 - 150, y, 0xFFFFFFFF, false);
            graphics.text(font, Component.translatable(entry.overridden()
                    ? "screen.veiled.game_settings.map_default" : "screen.veiled.game_settings.using_map_default", entry.mapDefault()),
                width / 2 - 150, y + 42, 0xFFAAAAAA, false);
            if (entry.overridden()) graphics.text(font,
                Component.translatable("screen.veiled.game_settings.effective", entry.effectiveValue()),
                width / 2 + 12, y + 42, 0xFFAAAAAA, false);
            if (dirty.contains(entry.id()) && !validInput(entry.id(), pendingValues.get(entry.id())))
                graphics.text(font, Component.translatable("screen.veiled.game_settings.invalid_value"),
                    width / 2 - 150, y + 54, 0xFFFF5555, false);
        }
        Component status = Component.translatable(view.valid() ? "validation.veiled.configuration.valid" : "validation.veiled.configuration.invalid");
        graphics.text(font, status, width / 2 - 150, height - 91, view.valid() ? 0xFF55FF55 : 0xFFFF5555, false);
        if (!view.valid() && !view.issueCodes().isEmpty()) graphics.text(font,
            Component.translatable("validation.veiled.game_config." + view.issueCodes().getFirst()),
            width / 2 - 150, height - 80, 0xFFFF5555, false);
    }

    private static String snakeCase(String value) {
        return value.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT);
    }
}
