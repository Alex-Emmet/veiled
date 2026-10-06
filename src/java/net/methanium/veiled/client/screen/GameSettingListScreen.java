package net.methanium.veiled.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientGameSettingsState;
import net.methanium.veiled.network.payload.ApplyGameSettingOverridesPayload;
import net.methanium.veiled.network.view.GameSettingEntryView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.components.Tooltip;

public final class GameSettingListScreen extends VeiledSubScreen implements GameSettingsViewConsumer, MatchSetupOwnedScreen {
    private int page;
    private Button apply;
    private final GameSettingDraft draft = new GameSettingDraft();
    private final java.util.function.Predicate<net.methanium.veiled.config.GameSettingDefinition> filter;
    public GameSettingListScreen(Screen back, Component title, java.util.function.Predicate<net.methanium.veiled.config.GameSettingDefinition> filter) {
        super(back, title);
        this.filter = filter;
    }
    public static GameSettingListScreen timing(Screen back) {
        return section(back, net.methanium.veiled.config.GameSettingSection.TIMING, "timing");
    }
    public static GameSettingListScreen rules(Screen back) {
        return section(back, net.methanium.veiled.config.GameSettingSection.MATCH_RULES, "rules");
    }
    public static GameSettingListScreen section(Screen back, net.methanium.veiled.config.GameSettingSection section, String title) {
        return new GameSettingListScreen(back, Component.translatable("screen.veiled.settings." + title),
            key -> key.ownerRoleId().isEmpty() && key.section() == section);
    }
    private java.util.List<GameSettingEntryView> entries() {
        var view = ClientGameSettingsState.view();
        return view == null ? java.util.List.of() : view.settings().stream()
            .filter(entry -> filter.test(net.methanium.veiled.config.GameSettingCatalog.require(entry.id()))).toList();
    }
    @Override public void refreshFromView() { refresh(); }
    @Override public void refreshFromGameSettings() { draft.reconcile(entries()); refresh(); }
    public void refresh() {
        clearWidgets(); init();
    }

    @Override protected void init() {
        var view = ClientGameSettingsState.view();
        if (view == null) return;
        var entries = entries();
        int perPage = Math.max(1, (height - 150) / 70);
        int pages = Math.max(1, (entries.size() + perPage - 1) / perPage);
        page = Math.max(0, Math.min(page, pages - 1));
        int start = page * perPage;
        for (int i = start; i < Math.min(entries.size(), start + perPage); i++) {
            GameSettingEntryView entry = entries.get(i);
            int row = i - start, y = 52 + row * 70;
            var definition = net.methanium.veiled.config.GameSettingCatalog.require(entry.id());
            Button reset = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.settings.reset"),
                button -> { draft.reset(entry.id()); refresh(); })
                .bounds(width / 2 + 74, y + 18, 76, 20).build());
            reset.active = entry.overridden() || draft.changing(entry.id());
            if (definition.type() == net.methanium.veiled.config.GameSettingType.BOOLEAN) {
                addBooleanEditor(entry, y);
            } else {
                addTextEditor(entry, definition, y, reset);
            }
        }
        if (page > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"),
            button -> { page--; refresh(); }).bounds(width / 2 - 150, height - 74, 70, 20).build());
        if (page + 1 < pages) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"),
            button -> { page++; refresh(); }).bounds(width / 2 + 80, height - 74, 70, 20).build());
        apply = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.game_settings.apply"), button -> applyPendingChanges())
            .bounds(width / 2 - 150, height - 50, 146, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"),
            button -> goBack()).bounds(width / 2 + 4, height - 50, 146, 20).build());
        updateApply();
    }

    private void addBooleanEditor(GameSettingEntryView entry, int y) {
        boolean current = Boolean.parseBoolean(draft.value(entry));
        Button toggle = Button.builder(Component.translatable(current
                ? "screen.veiled.settings.enabled" : "screen.veiled.settings.disabled"), button -> {
            draft.edit(entry.id(), Boolean.toString(!current));
            refresh();
        }).bounds(width / 2 - 150, y + 18, 220, 20).build();
        settingTooltip(entry).ifPresent(tooltip -> toggle.setTooltip(Tooltip.create(tooltip)));
        addRenderableWidget(toggle);
    }

    private void addTextEditor(GameSettingEntryView entry,
            net.methanium.veiled.config.GameSettingDefinition definition, int y, Button reset) {
            EditBox value = new EditBox(font, width / 2 - 150, y + 18, 220, 20, Component.empty());
            value.setMaxLength(64);
            value.setValue(draft.value(entry));
            if (definition.type() == net.methanium.veiled.config.GameSettingType.TICKS)
                value.setTooltip(Tooltip.create(Component.translatable("screen.veiled.game_settings.duration_hint")));
            else settingTooltip(entry).ifPresent(tooltip -> value.setTooltip(Tooltip.create(tooltip)));
            addRenderableWidget(value);
            value.setResponder(text -> {
                draft.edit(entry.id(), text); reset.active = true; updateApply();
            });
    }

    private static java.util.Optional<Component> settingTooltip(GameSettingEntryView entry) {
        String key = "setting.veiled." + snakeCase(entry.id()) + ".tooltip";
        return net.minecraft.locale.Language.getInstance().has(key)
            ? java.util.Optional.of(Component.translatable(key)) : java.util.Optional.empty();
    }

    private void updateApply() {
        if (apply == null) return;
        apply.active = !draft.empty() && draft.valid();
        apply.setTooltip(draft.valid() ? null : Tooltip.create(Component.translatable("screen.veiled.game_settings.invalid_value")));
    }

    private void applyPendingChanges() {
        if (!draft.valid() || draft.empty()) return;
        ClientPlayNetworking.send(new ApplyGameSettingOverridesPayload(draft.changes()));
    }

    @Override public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics,
            int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        var view = ClientGameSettingsState.view(); if (view == null) return;
        var entries = entries();
        graphics.text(font, Component.translatable("screen.veiled.game_settings.map", view.mapId()),
            width / 2 - 150, 28, 0xFFFFFFFF, false);
        int perPage = Math.max(1, (height - 150) / 70), start = page * perPage;
        for (int i = start; i < Math.min(entries.size(), start + perPage); i++) {
            var entry = entries.get(i); int y = 52 + (i - start) * 70;
            var definition = net.methanium.veiled.config.GameSettingCatalog.require(entry.id());
            graphics.text(font, Component.translatable("setting.veiled." + snakeCase(entry.id())), width / 2 - 150, y, 0xFFFFFFFF, false);
            graphics.text(font, Component.translatable(entry.overridden()
                    ? "screen.veiled.settings.custom_default" : "screen.veiled.game_settings.using_map_default", entry.mapDefault()),
                width / 2 - 150, y + 42, 0xFFAAAAAA, false);
            boolean automatic = definition.ownerRoleId().isPresent()
                && entry.inputValue().equals("0")
                && definition.type() == net.methanium.veiled.config.GameSettingType.INTEGER;
            boolean effectiveDiffers = definition.type() != net.methanium.veiled.config.GameSettingType.TICKS
                && !entry.effectiveValue().equals(entry.inputValue());
            if (!draft.invalid(entry.id()) && (automatic || effectiveDiffers))
                graphics.text(font,
                    Component.translatable(automatic
                        ? "screen.veiled.game_settings.automatic_value"
                        : "screen.veiled.game_settings.effective_value", entry.effectiveValue()),
                    width / 2 - 150, y + 54, 0xFFAAAAAA, false);
            if (draft.invalid(entry.id()))
                graphics.text(font, Component.translatable("screen.veiled.game_settings.invalid_value"),
                    width / 2 - 150, y + 54, 0xFFFF5555, false);
        }
        Component status = Component.translatable(view.valid() ? "validation.veiled.configuration.valid" : "validation.veiled.configuration.invalid");
        graphics.text(font, status, width / 2 - 150, height - 91, view.valid() ? 0xFF55FF55 : 0xFFFF5555, false);
        if (!view.valid() && !view.issues().isEmpty()) {
            var issue = view.issues().stream()
                .filter(candidate -> entries.stream().anyMatch(entry -> entry.id().equals(candidate.settingId())))
                .findFirst().orElse(view.issues().getFirst());
            graphics.text(font,
                Component.translatable("validation.veiled.game_config." + issue.code(),
                    issue.arguments().toArray(Object[]::new)),
                width / 2 - 150, height - 80, 0xFFFF5555, false);
        }
    }

    private static String snakeCase(String value) {
        return value.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT);
    }
}
