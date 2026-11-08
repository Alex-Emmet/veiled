package net.methanium.veiled.client.screen;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.methanium.veiled.client.ClientGameSettingsState;
import net.methanium.veiled.config.*;
import net.methanium.veiled.network.view.GameSettingEntryView;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class GameSettingListScreen extends SetupScreen implements GameSettingsViewConsumer {
    private int page;
    private Button apply;
    protected final GameSettingDraft draft = SetupDashboardModel.get().settings;
    private final Predicate<GameSettingDefinition> filter;
    private final Map<String, EditBox> fields = new HashMap<>();
    private String highlightedSettingId;
    private boolean positionedHighlight;
    private String query = "";
    private boolean overriddenOnly;
    private EditBox search;

    public GameSettingListScreen(Screen back, Component title, Predicate<GameSettingDefinition> filter) {
        super(back, title); this.filter = filter;
    }
    public static GameSettingListScreen timing(Screen back) { return section(back, GameSettingSection.TIMING, "timing"); }
    public static GameSettingListScreen rules(Screen back) { return section(back, GameSettingSection.MATCH_RULES, "rules"); }
    public static GameSettingListScreen section(Screen back, GameSettingSection section, String title) {
        return new GameSettingListScreen(back, Component.translatable("screen.veiled.settings." + title),
            key -> key.ownerRoleId().isEmpty() && key.section() == section);
    }
    public GameSettingListScreen highlight(String id) { highlightedSettingId = id; positionedHighlight = false; return this; }
    protected boolean includes(GameSettingDefinition key) { return filter.test(key); }
    protected List<GameSettingEntryView> categoryEntries() {
        var view = SetupDashboardModel.get().settingsView();
        return view == null ? List.of() : view.settings().stream()
            .filter(entry -> includes(GameSettingCatalog.require(entry.id())))
            .toList();
    }
    protected List<GameSettingEntryView> entries() {
        var view = SetupDashboardModel.get().settingsView();
        return view == null ? List.of() : view.settings().stream()
            .filter(entry -> !query.isBlank() || includes(GameSettingCatalog.require(entry.id())))
            .filter(entry -> !overriddenOnly || entry.overridden() || draft.changing(entry.id()))
            .filter(entry -> entry.id().toLowerCase(java.util.Locale.ROOT).contains(query.toLowerCase(java.util.Locale.ROOT))
                || settingName(entry.id()).getString().toLowerCase(java.util.Locale.ROOT).contains(query.toLowerCase(java.util.Locale.ROOT)))
            .toList();
    }
    protected void addCategoryControls() {}
    protected void addResetControls() {}
    protected final void categoryChanged() { page = 0; refresh(); }
    @Override public void refreshFromView() { refresh(); }
    @Override public void refreshFromGameSettings() {
        refresh();
    }
    public void refresh() {
        boolean searchFocused = search != null && getFocused() == search;
        int searchCursor = search == null ? 0 : search.getCursorPosition();
        String focused = fields.entrySet().stream().filter(entry -> entry.getValue() == getFocused())
            .map(Map.Entry::getKey).findFirst().orElse(null);
        int cursor = focused == null ? 0 : fields.get(focused).getCursorPosition();
        clearWidgets(); init();
        EditBox field = fields.get(focused);
        if (searchFocused) {
            setFocused(search); search.setCursorPosition(Math.min(searchCursor, query.length()));
            search.setHighlightPos(search.getCursorPosition());
        }
        if (field != null) {
            setFocused(field); field.setCursorPosition(Math.min(cursor, field.getValue().length()));
            field.setHighlightPos(field.getCursorPosition());
        }
    }
    private int rowTop() { return 82; }
    private int nameHeight() {
        return Math.max(font.lineHeight, entries().stream().mapToInt(entry -> font.split(settingName(entry.id()),
            SetupLayout.contentWidth(width)).size() * (font.lineHeight + 1)).max().orElse(font.lineHeight));
    }
    private int rowHeight() {
        boolean durations = entries().stream().anyMatch(entry -> GameSettingCatalog.require(entry.id()).type() == GameSettingType.TICKS);
        return nameHeight() + 20 + font.lineHeight + 9 + (durations ? font.lineHeight + 2 : 0);
    }
    private int pageSize() { return Math.max(0, (height - 88 - rowTop()) / rowHeight()); }

    @Override protected void init() {
        fields.clear();
        int x = SetupLayout.left(width), w = SetupLayout.contentWidth(width);
        addCategoryControls();
        search = new EditBox(font, x, 56, (w - 6) / 2, 20, Component.translatable("screen.veiled.settings.search"));
        search.setHint(Component.translatable("screen.veiled.settings.search"));
        search.setValue(query);
        addRenderableWidget(search);
        search.setResponder(value -> { query = value; page = 0; refresh(); });
        addRenderableWidget(Button.builder(Component.translatable(overriddenOnly
            ? "screen.veiled.settings.overridden_only" : "screen.veiled.settings.show_all"), ignored -> {
                overriddenOnly = !overriddenOnly; page = 0; refresh();
            }).bounds(x + (w + 6) / 2, 56, (w - 6) / 2, 20).build());
        var entries = entries();
        int perPage = pageSize();
        int pages = perPage == 0 ? 1 : Math.max(1, (entries.size() + perPage - 1) / perPage);
        if (!positionedHighlight && highlightedSettingId != null && perPage > 0) {
            for (int i = 0; i < entries.size(); i++) if (entries.get(i).id().equals(highlightedSettingId)) page = i / perPage;
            positionedHighlight = true;
        }
        page = Math.max(0, Math.min(page, pages - 1));
        for (int i = page * perPage; i < Math.min(entries.size(), (page + 1) * perPage); i++) {
            var entry = entries.get(i);
            int y = rowTop() + (i - page * perPage) * rowHeight() + nameHeight() + 3;
            var definition = GameSettingCatalog.require(entry.id());
            int resetWidth = 48;
            Button reset = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.settings.reset"),
                ignored -> { draft.reset(entry.id()); refresh(); }).bounds(x + w - resetWidth, y, resetWidth, 20).build());
            reset.active = !SetupDashboardModel.get().busy() && (entry.overridden() || draft.changing(entry.id()));
            var editor = GameSettingWidgetFactory.create(definition, draft.value(entry), x, y, w - resetWidth - 6,
                text -> { draft.edit(entry.id(), text); reset.active = true; updateApply(); });
            addRenderableWidget(editor.widget());
            editor.widget().active = !SetupDashboardModel.get().busy();
            if (editor.widget() instanceof EditBox value) fields.put(entry.id(), value);
        }
        if (page > 0) addRenderableWidget(Button.builder(Component.literal("<"), ignored -> { page--; refresh(); })
            .bounds(x, height - 82, 24, 20).build());
        if (page + 1 < pages) addRenderableWidget(Button.builder(Component.literal(">"), ignored -> { page++; refresh(); })
            .bounds(x + w - 24, height - 82, 24, 20).build());
        addResetControls();
        apply = addRenderableWidget(Button.builder(Component.translatable(net.methanium.veiled.client.ClientSetupOperations.awaitingAcknowledgment()
                ? "screen.veiled.setup.retry_apply" : "screen.veiled.game_settings.apply"), ignored -> {
            if (net.methanium.veiled.client.ClientSetupOperations.awaitingAcknowledgment()) {
                net.methanium.veiled.client.ClientSetupOperations.retry();
                return;
            }
            if (!draft.valid()) return;
            SetupDashboardModel.get().apply();
            refresh();
        }).bounds(x, SetupLayout.footerY(height), (w - 6) / 2, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(x + (w + 6) / 2, SetupLayout.footerY(height), (w - 6) / 2, 20).build());
        updateApply();
    }
    private void updateApply() {
        if (apply == null) return;
        apply.active = net.methanium.veiled.client.ClientSetupOperations.awaitingAcknowledgment() || SetupDashboardModel.get().canApply();
        apply.setTooltip(draft.valid() ? null : Tooltip.create(Component.translatable("screen.veiled.game_settings.invalid_value")));
    }
    @Override public void onClose() {
        goBack();
    }
    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (RoomNavigation.shortcut(event)) return true;
        if (minecraft.options.keyInventory.matches(event)) {
            if (getFocused() instanceof EditBox field) return field.keyPressed(event);
            onClose(); return true;
        }
        return super.keyPressed(event);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int x = SetupLayout.left(width), w = SetupLayout.contentWidth(width), perPage = pageSize();
        var entries = entries();
        for (int i = page * perPage; i < Math.min(entries.size(), (page + 1) * perPage); i++) {
            var entry = entries.get(i);
            int y = rowTop() + (i - page * perPage) * rowHeight();
            int nameWidth = w;
            var name = settingName(entry.id());
            int lineY = y;
            for (var line : font.split(name, nameWidth)) {
                graphics.text(font, line, x, lineY, entry.id().equals(highlightedSettingId) ? 0xFFFFFF55 : 0xFFFFFFFF, false);
                lineY += font.lineHeight + 1;
            }
            var definition = GameSettingCatalog.require(entry.id());
            if (mouseX >= x && mouseX < x + nameWidth && mouseY >= y && mouseY < y + 20)
                graphics.setTooltipForNextFrame(font, name.copy().append("\n").append(GameSettingText.tooltip(definition).orElse(Component.empty())), mouseX, mouseY);
            Component detail = null;
            if (draft.invalid(entry.id())) detail = Component.translatable("screen.veiled.game_settings.invalid_value");
            else if (entry.overridden() || draft.changing(entry.id())) detail = Component.translatable("screen.veiled.settings.custom_default", entry.mapDefault());
            else if (definition.isAutomaticValue(definition.parse(entry.inputValue())))
                detail = Component.translatable("screen.veiled.game_settings.automatic_value", entry.effectiveValue());
            if (detail != null) graphics.text(font, font.plainSubstrByWidth(detail.getString(), w), x, y + nameHeight() + 25,
                draft.invalid(entry.id()) ? 0xFFFF5555 : 0xFFAAAAAA, false);
            if (definition.type() == GameSettingType.TICKS) graphics.text(font,
                font.plainSubstrByWidth(Component.translatable("screen.veiled.game_settings.duration_units").getString(), w),
                x, y + nameHeight() + 27 + font.lineHeight, 0xFFAAAAAA, false);
        }
        Component status = Component.translatable(!draft.empty() ? "screen.veiled.setup.unsaved_changes"
            : ClientGameSettingsState.view() == null ? "screen.veiled.setup.loading"
            : ClientGameSettingsState.view().valid() ? "validation.veiled.configuration.valid" : "validation.veiled.configuration.invalid");
        graphics.text(font, font.plainSubstrByWidth(status.getString(), Math.max(1, w - 58)), x + 28, height - 76, 0xFFAAAAAA, false);
    }
    private static Component settingName(String id) {
        return Component.translatable("setting.veiled." + id.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT));
    }
}
