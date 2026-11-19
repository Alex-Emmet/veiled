package net.methanium.veiled.client.screen.setup.settings;

import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.config.settings.GameSettingDefinition;
import net.methanium.veiled.config.settings.GameSettingSection;
import net.methanium.veiled.config.settings.GameSettingType;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.dashboard.SetupLayout;
import net.methanium.veiled.client.screen.setup.dashboard.SetupScreen;

import net.methanium.veiled.client.screen.widgets.VerticalScrollState;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.methanium.veiled.client.setup.ClientGameSettingsState;
import net.methanium.veiled.network.view.setup.settings.GameSettingEntryView;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class GameSettingListScreen extends SetupScreen implements GameSettingsViewConsumer {
    private int page;
    private final VerticalScrollState rowsScroll = new VerticalScrollState();
    private final java.util.List<net.minecraft.client.gui.components.AbstractWidget> rowWidgets = new java.util.ArrayList<>();
    private int rowsBottom() { return Math.max(rowTop(), height - 88); }
    private void positionRows(int delta) {
        for (var widget : rowWidgets) widget.setY(widget.getY() + delta);
        updateRowVisibility();
    }
    private void updateRowVisibility() {
        for (var widget : rowWidgets)
            widget.visible = widget.getY() >= rowTop() && widget.getBottom() <= rowsBottom();
    }
    private Button apply;
    protected final GameSettingDraft draft = SetupDashboardModel.get().settingsDraft();
    private final Predicate<GameSettingDefinition> filter;
    private final Map<String, EditBox> fields = new HashMap<>();
    private String highlightedSettingId;
    private boolean positionedHighlight;
    private String query = "";
    private boolean overriddenOnly;
    private boolean allRules;
    private EditBox search;
    private boolean deferredRefresh;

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
            .filter(entry -> allRules || includes(GameSettingCatalog.require(entry.id())))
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
        if (getFocused() instanceof EditBox) {
            deferredRefresh = true;
            updateApply();
            return;
        }
        rebuild();
    }
    private void rebuild() {
        deferredRefresh = false;
        boolean searchFocused = search != null && getFocused() == search;
        String focused = fields.entrySet().stream().filter(entry -> entry.getValue() == getFocused())
            .map(Map.Entry::getKey).findFirst().orElse(null);
        int cursor = focused == null ? 0 : fields.get(focused).getCursorPosition();
        clearWidgets(); init();
        EditBox field = fields.get(focused);
        if (searchFocused) {
            setFocused(search);
        }
        if (field != null) {
            setFocused(field); field.setCursorPosition(Math.min(cursor, field.getValue().length()));
            field.setHighlightPos(field.getCursorPosition());
        }
    }
    @Override public void tick() {
        super.tick();
        if (deferredRefresh && !(getFocused() instanceof EditBox)) rebuild();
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
    private int pageSize() { return Math.max(1, entries().size()); }

    @Override protected void init() {
        fields.clear(); rowWidgets.clear();
        rowsScroll.clamp(entries().size() * rowHeight(), rowsBottom() - rowTop());
        int x = SetupLayout.left(width), w = SetupLayout.contentWidth(width);
        addCategoryControls();
        int controlWidth = Math.max(1, (w - 12) / 3);
        if (search == null || search.getX() != x || search.getWidth() != controlWidth) {
            search = new EditBox(font, x, 56, controlWidth, 20, Component.translatable("screen.veiled.settings.search"));
            search.setHint(Component.translatable("screen.veiled.settings.search"));
            search.setValue(query);
        }
        addRenderableWidget(search);
        search.setResponder(value -> { query = value; page = 0; rebuild(); });
        addRenderableWidget(Button.builder(Component.translatable(overriddenOnly
            ? "screen.veiled.settings.overridden_only" : "screen.veiled.settings.show_all"), ignored -> {
                overriddenOnly = !overriddenOnly; page = 0; refresh();
            }).bounds(x + controlWidth + 6, 56, controlWidth, 20).build());
        addRenderableWidget(Button.builder(Component.translatable(allRules
            ? "screen.veiled.settings.scope_all" : "screen.veiled.settings.scope_category"), ignored -> {
                allRules = !allRules; page = 0; refresh();
            }).bounds(x + (controlWidth + 6) * 2, 56, controlWidth, 20).build());
        var entries = entries();
        int perPage = pageSize();
        int pages = perPage == 0 ? 1 : Math.max(1, (entries.size() + perPage - 1) / perPage);
        if (!positionedHighlight && highlightedSettingId != null && perPage > 0) {
            for (int i = 0; i < entries.size(); i++) if (entries.get(i).id().equals(highlightedSettingId)) page = i / perPage;
            for (int i = 0; i < entries.size(); i++) if (entries.get(i).id().equals(highlightedSettingId))
                rowsScroll.scrollTo(i * rowHeight(), entries.size() * rowHeight(), rowsBottom() - rowTop());
            positionedHighlight = true;
        }
        page = Math.max(0, Math.min(page, pages - 1));
        for (int i = page * perPage; i < Math.min(entries.size(), (page + 1) * perPage); i++) {
            var entry = entries.get(i);
            int y = rowTop() + (i - page * perPage) * rowHeight() + nameHeight() + 3 - rowsScroll.offset();
            var definition = GameSettingCatalog.require(entry.id());
            int resetWidth = 48;
            Button reset = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.settings.reset"),
                ignored -> { draft.reset(entry.id()); refresh(); }).bounds(x + w - resetWidth, y, resetWidth, 20).build());
            rowWidgets.add(reset);
            reset.active = !SetupDashboardModel.get().busy() && (entry.overridden() || draft.changing(entry.id()));
            var editor = GameSettingWidgetFactory.create(definition, draft.value(entry), x, y, w - resetWidth - 6,
                text -> { draft.edit(entry.id(), text); reset.active = true; updateApply(); });
            addRenderableWidget(editor.widget()); rowWidgets.add(editor.widget());
            editor.widget().active = !SetupDashboardModel.get().busy();
            if (editor.widget() instanceof EditBox value) fields.put(entry.id(), value);
        }
        if (page > 0) addRenderableWidget(Button.builder(Component.literal("<"), ignored -> { page--; refresh(); })
            .bounds(x, height - 82, 24, 20).build());
        if (page + 1 < pages) addRenderableWidget(Button.builder(Component.literal(">"), ignored -> { page++; refresh(); })
            .bounds(x + w - 24, height - 82, 24, 20).build());
        updateRowVisibility();
        addResetControls();
        if (!embedded) {
        apply = addRenderableWidget(Button.builder(Component.translatable(net.methanium.veiled.client.setup.ClientSetupOperations.awaitingAcknowledgment()
                ? "screen.veiled.setup.retry_apply" : "screen.veiled.game_settings.apply"), ignored -> {
            if (net.methanium.veiled.client.setup.ClientSetupOperations.awaitingAcknowledgment()) {
                net.methanium.veiled.client.setup.ClientSetupOperations.retry();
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
    }
    private void updateApply() {
        if (apply == null) return;
        apply.active = net.methanium.veiled.client.setup.ClientSetupOperations.awaitingAcknowledgment() || SetupDashboardModel.get().canApply();
        apply.setTooltip(draft.valid() ? null : Tooltip.create(Component.translatable("screen.veiled.game_settings.invalid_value")));
    }
    @Override public void onClose() {
        goBack();
    }
    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (minecraft.options.keyInventory.matches(event)) {
            if (getFocused() instanceof EditBox field) return field.keyPressed(event);
            onClose(); return true;
        }
        return super.keyPressed(event);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        for (var widget : rowWidgets) widget.visible = false;
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        updateRowVisibility();
        graphics.enableScissor(0, rowTop(), width, rowsBottom());
        for (var widget : rowWidgets) widget.extractRenderState(graphics, mouseX, mouseY, delta);
        int x = SetupLayout.left(width), w = SetupLayout.contentWidth(width), perPage = pageSize();
        var entries = entries();
        for (int i = page * perPage; i < Math.min(entries.size(), (page + 1) * perPage); i++) {
            var entry = entries.get(i);
            int y = rowTop() + (i - page * perPage) * rowHeight() - rowsScroll.offset();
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
        graphics.disableScissor();
        Component status = Component.translatable(!draft.empty() ? "screen.veiled.setup.unsaved_changes"
            : ClientGameSettingsState.view() == null ? "screen.veiled.setup.loading"
            : ClientGameSettingsState.view().valid() ? "validation.veiled.configuration.valid" : "validation.veiled.configuration.invalid");
        graphics.text(font, font.plainSubstrByWidth(status.getString(), Math.max(1, w - 58)), x + 28, height - 76, 0xFFAAAAAA, false);
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (y < rowTop() || y >= rowsBottom()) return super.mouseScrolled(x, y, horizontal, vertical);
        int before = rowsScroll.offset();
        if (!rowsScroll.scroll(vertical, entries().size() * rowHeight(), rowsBottom() - rowTop())) return false;
        positionRows(before - rowsScroll.offset());
        return true;
    }
    @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        boolean inRows = event.y() >= rowTop() && event.y() < rowsBottom();
        if (!inRows) for (var widget : rowWidgets) widget.visible = false;
        boolean handled = super.mouseClicked(event, doubleClick);
        updateRowVisibility();
        return handled;
    }
    private Component settingName(String id) {
        var name = Component.translatable("setting.veiled." + id.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT));
        if (!allRules) return name;
        var definition = GameSettingCatalog.require(id);
        var category = definition.ownerRoleId().map(role -> Component.translatable("role.veiled." + role + ".name"))
            .orElseGet(() -> Component.translatable("screen.veiled.setup.section." + definition.section().name().toLowerCase(java.util.Locale.ROOT)));
        return category.copy().append(" / ").append(name);
    }
}
