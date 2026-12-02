package net.methanium.veiled.client.screen.setup.settings;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.methanium.veiled.client.screen.setup.dashboard.SetupConfirmScreen;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;
import net.methanium.veiled.client.screen.setup.room.RoomPage;
import net.methanium.veiled.client.screen.setup.room.RoomPageHost;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.screen.widgets.VerticalScrollState;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.config.settings.GameSettingSection;
import net.methanium.veiled.network.view.setup.settings.GameSettingEntryView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

public final class GameSettingsPage implements RoomPage {
    private static final GameSettingSection[] SECTIONS = { GameSettingSection.TIMING, GameSettingSection.MATCH_RULES,
        GameSettingSection.MOVEMENT, GameSettingSection.PRESENTATION, GameSettingSection.PROMPTS, GameSettingSection.VOICE };
    private record Row(GameSettingEntryView entry, int y, int nameHeight) {}
    private record Control(AbstractWidget widget, int y) {}
    private final VerticalScrollState scroll = new VerticalScrollState();
    private final List<Control> controls = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private java.util.function.Predicate<net.methanium.veiled.config.settings.GameSettingDefinition> filter;
    private final Map<String, GameSettingWidgetFactory.SettingValueEditor> editors = new HashMap<>();
    private final Map<String, Button> resets = new HashMap<>();
    private final GameSettingDraft draft = SetupDashboardModel.get().settingsDraft();
    private RoomPageHost host;
    private EditBox search;
    private int section = -1;
    private String roleScope;
    private String highlightedSettingId;
    private boolean positionedHighlight;
    private boolean overridesOnly;
    private List<GameSettingEntryView> entries = List.of();
    private Object projection;
    private GameSettingDraft.Snapshot draftSnapshot;
    private int contentHeight;

    public GameSettingsPage() {}

    GameSettingsPage(java.util.function.Predicate<net.methanium.veiled.config.settings.GameSettingDefinition> filter) {
        this.filter = filter;
    }

    void highlight(String id) { highlightedSettingId = id; positionedHighlight = false; }

    public GameSettingsPage(GameSettingSection section, String highlightedSettingId) {
        this.section = java.util.Arrays.asList(SECTIONS).indexOf(section);
        this.highlightedSettingId = highlightedSettingId;
    }

    public GameSettingsPage(String roleId, String highlightedSettingId) {
        this.roleScope = roleId;
        this.highlightedSettingId = highlightedSettingId;
    }

    @Override public void mount(RoomPageHost host) {
        this.host = host;
        rebuild(false);
    }

    @Override public void refresh() {
        if (host == null) return;
        var view = SetupDashboardModel.get().settingsView();
        var snapshot = draft.snapshot();
        if (view != projection || !snapshot.equals(draftSnapshot)) rebuild(true);
        else reconcile();
    }

    @Override public void tick() { refresh(); }

    private List<GameSettingEntryView> matchingEntries() {
        var view = SetupDashboardModel.get().settingsView();
        if (view == null) return List.of();
        String query = search == null ? "" : search.getValue().strip().toLowerCase(Locale.ROOT);
        return view.settings().stream().filter(entry -> {
            var definition = GameSettingCatalog.require(entry.id());
            return (filter == null || filter.test(definition))
                && (roleScope != null ? definition.ownerRoleId().filter(roleScope::equals).isPresent()
                    : section < 0 || definition.ownerRoleId().isEmpty() && definition.section() == SECTIONS[section])
                && (!overridesOnly || entry.overridden() || draft.changing(entry.id()))
                && (entry.id().toLowerCase(Locale.ROOT).contains(query)
                    || name(entry).getString().toLowerCase(Locale.ROOT).contains(query));
        }).toList();
    }

    private void rebuild(boolean remove) {
        boolean searchFocused = search != null && host.screen().getFocused() == search;
        var focused = host.screen().getFocused();
        if (remove) host.clear(controls.stream().map(Control::widget));
        controls.clear();
        resets.clear();
        rows.clear();
        projection = SetupDashboardModel.get().settingsView();
        draftSnapshot = draft.snapshot();
        entries = matchingEntries();
        int x = left(), width = contentWidth();
        int third = Math.max(1, (width - 8) / 3);
        add(Button.builder(scopeName(), button -> {
                roleScope = null;
                filter = null;
                section = section + 1 == SECTIONS.length ? -1 : section + 1;
                scroll.scrollTo(0, 0, host.body().height());
                rebuild(true);
            }).bounds(x, 0, third, 20).build());
        if (search == null) {
            search = new EditBox(Minecraft.getInstance().font, x, 0, third, 20, Component.translatable("screen.veiled.settings.search"));
            search.setHint(Component.translatable("screen.veiled.settings.search"));
            search.setResponder(value -> rebuild(true));
        }
        search.setX(x + third + 4); search.setY(0); search.setWidth(third); add(search);
        add(Button.builder(Component.translatable(overridesOnly ? "screen.veiled.settings.overridden_only" : "screen.veiled.settings.show_all"), button -> {
            overridesOnly = !overridesOnly; rebuild(true);
        }).bounds(x + 2 * (third + 4), 0, Math.max(1, width - 2 * (third + 4)), 20).build());
        int half = Math.max(1, (width - 4) / 2);
        add(Button.builder(Component.translatable("screen.veiled.setup.reset_category").append(" · ").append(scopeName()), button -> reset(false))
            .bounds(x, 24, half, 20).build());
        add(Button.builder(Component.translatable("screen.veiled.setup.reset_all"), button -> reset(true))
            .bounds(x + half + 4, 24, half, 20).build());
        int nextY = 48;
        var font = Minecraft.getInstance().font;
        for (var entry : entries) {
            int y = nextY;
            int nameHeight = font.split(name(entry), width).size() * (font.lineHeight + 1);
            rows.add(new Row(entry, y, nameHeight));
            int editorY = y + nameHeight + 3;
            nextY = editorY + 20 + (font.lineHeight + 2) * 3 + 5;
            var editor = editors.computeIfAbsent(entry.id(), id -> GameSettingWidgetFactory.create(GameSettingCatalog.require(id),
                draft.value(entry), x, editorY, width - 54, value -> { draft.edit(id, value); reconcile(); }));
            editor.syncFromModel(draft.value(entry));
            editor.widget().setX(x); editor.widget().setY(editorY); editor.widget().setWidth(width - 54);
            add(editor.widget());
            var reset = add(Button.builder(Component.translatable("screen.veiled.settings.reset"), button -> {
                draft.reset(entry.id()); editor.syncFromModel(draft.value(entry)); refresh();
            }).bounds(x + width - 48, editorY, 48, 20).build());
            resets.put(entry.id(), reset);
        }
        contentHeight = nextY;
        scroll.clamp(contentHeight, host.body().height());
        if (!positionedHighlight && highlightedSettingId != null) {
            for (var row : rows) if (row.entry().id().equals(highlightedSettingId))
                scroll.scrollTo(row.y(), contentHeight, host.body().height());
            positionedHighlight = true;
        }
        position();
        reconcile();
        if (searchFocused && search.visible) host.screen().setFocused(search);
        else if (focused instanceof AbstractWidget widget && widget.visible && controls.stream().anyMatch(control -> control.widget() == widget))
            host.screen().setFocused(widget);
    }

    private void reset(boolean all) {
        var model = SetupDashboardModel.get();
        if (model.editBlockedReason() != null) return;
        var screen = new SetupConfirmScreen(host.screen(), Component.translatable(all
            ? "screen.veiled.setup.reset_all_confirm" : "screen.veiled.setup.reset_category_confirm"), () -> {
                var view = model.settingsView();
                if (view == null) return;
                for (var entry : view.settings()) {
                    var definition = GameSettingCatalog.require(entry.id());
                    if ((all || ((filter == null || filter.test(definition)) && (roleScope != null ? definition.ownerRoleId().filter(roleScope::equals).isPresent()
                            : section < 0 || definition.ownerRoleId().isEmpty() && definition.section() == SECTIONS[section])))
                            && (entry.overridden() || draft.changing(entry.id()))) draft.reset(entry.id());
                }
                refresh();
            });
        Minecraft.getInstance().gui.setScreen(RoomNavigation.child(host.screen(), screen));
    }

    private <W extends AbstractWidget> W add(W widget) {
        controls.add(new Control(widget, widget.getY())); host.add().accept(widget); return widget;
    }

    private void position() {
        for (var control : controls) host.position(control.widget(), control.y() - scroll.offset());
    }

    private void reconcile() {
        boolean editable = SetupDashboardModel.get().editBlockedReason() == null;
        for (var entry : entries) {
            var editor = editors.get(entry.id());
            var reset = resets.get(entry.id());
            if (editor == null || reset == null) continue;
            editor.setEnabled(editable && editor.widget().visible);
            reset.active = editable && reset.visible && (entry.overridden() || draft.changing(entry.id()));
        }
    }

    @Override public boolean scroll(double amount) {
        if (!scroll.scroll(amount, contentHeight, host.body().height())) return false;
        position(); reconcile(); return true;
    }

    @Override public void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        var font = Minecraft.getInstance().font;
        host.extract(graphics, mouseX, mouseY, () -> {
            Component tooltip = null;
            var model = SetupDashboardModel.get();
            boolean previewed = model.preview() != null && model.preview().settings() != null;
            var committed = net.methanium.veiled.client.setup.ClientSetupSnapshotState.settings();
            var pendingResets = draft.snapshot().clear();
            for (var row : rows) {
                var entry = row.entry();
                int y = host.body().top() + row.y() - scroll.offset();
                if (host.body().contains(mouseX, mouseY) && mouseX >= left() && mouseX < left() + contentWidth()
                        && mouseY >= y && mouseY < y + row.nameHeight())
                    tooltip = name(entry).copy().append("\n").append(GameSettingText.tooltip(GameSettingCatalog.require(entry.id())).orElse(Component.empty()));
                for (var line : font.split(name(entry), contentWidth())) {
                    graphics.text(font, line, left(), y, entry.id().equals(highlightedSettingId) ? 0xFFFFFF55 : 0xFFFFFFFF, false);
                    y += font.lineHeight + 1;
                }
                y += 26;
                var defaultText = Component.translatable("screen.veiled.settings.map_default", entry.mapDefault());
                graphics.text(font, font.plainSubstrByWidth(defaultText.getString(), contentWidth()), left(), y, 0xFFAAAAAA, false);
                y += font.lineHeight + 2;
                var effective = entry;
                if ((!previewed || draft.invalid(entry.id())) && committed != null)
                    effective = committed.settings().stream().filter(item -> item.id().equals(entry.id())).findFirst().orElse(entry);
                var effectiveText = Component.translatable(previewed && !draft.invalid(entry.id())
                    ? "screen.veiled.settings.preview_effective" : "screen.veiled.settings.current_effective", effective.effectiveValue());
                graphics.text(font, font.plainSubstrByWidth(effectiveText.getString(), contentWidth()), left(), y, 0xFFAAAAAA, false);
                y += font.lineHeight + 2;
                Component state = draft.invalid(entry.id()) ? Component.translatable("screen.veiled.game_settings.invalid_value")
                    : pendingResets.contains(entry.id()) ? Component.translatable("screen.veiled.settings.pending_reset")
                    : draft.changing(entry.id()) ? Component.translatable("screen.veiled.settings.pending_change")
                    : entry.overridden() ? Component.translatable("screen.veiled.settings.custom_default", entry.mapDefault()) : null;
                if (state != null) graphics.text(font, font.plainSubstrByWidth(state.getString(), contentWidth()), left(), y,
                    draft.invalid(entry.id()) ? 0xFFFF5555 : 0xFFAAAAAA, false);
            }
            return tooltip;
        });
    }

    private Component scopeName() {
        if (roleScope != null) return Component.translatable("role.veiled." + roleScope + ".name");
        if (filter != null && !entries.isEmpty()) {
            var owner = GameSettingCatalog.require(entries.getFirst().id()).ownerRoleId();
            if (owner.isPresent()) return Component.translatable("role.veiled." + owner.get() + ".name");
        }
        return section < 0 ? Component.translatable("screen.veiled.settings.scope_all")
            : Component.translatable("screen.veiled.setup.section." + SECTIONS[section].name().toLowerCase(Locale.ROOT));
    }

    private Component name(GameSettingEntryView entry) {
        var definition = GameSettingCatalog.require(entry.id());
        var label = Component.translatable(GameSettingText.labelKey(definition));
        if (section >= 0) return label;
        var owner = definition.ownerRoleId().map(role -> Component.translatable("role.veiled." + role + ".name"))
            .orElseGet(() -> Component.translatable("screen.veiled.setup.section." + definition.section().name().toLowerCase(Locale.ROOT)));
        return owner.append(" / ").append(label);
    }
    private int contentWidth() { return Math.min(640, Math.max(60, host.body().width() - 16)); }
    private int left() { return host.body().left() + (host.body().width() - contentWidth()) / 2; }
}
