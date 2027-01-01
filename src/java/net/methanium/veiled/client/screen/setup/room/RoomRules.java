package net.methanium.veiled.client.screen.setup.room;

import java.util.Comparator;
import java.util.List;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.settings.GameSettingWidgetFactory;
import net.methanium.veiled.client.screen.setup.settings.RuleValueText;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/** Rule rows with their explanation. The host edits them, guests only read them. */
final class RoomRules {
    record Rule(String id, String value, String mapValue) {
        boolean changed() { return !RuleValueText.same(id, value, mapValue); }
    }

    static final int ROW = 15;
    private final boolean editable;
    private String selected, editing;
    private EditBox field;
    private boolean invalidInput, entered;

    RoomRules(boolean editable) { this.editable = editable; }

    /** Every rule this player may see. Guests receive the global rules from the public reference. */
    static List<Rule> all(boolean editable) {
        if (editable) {
            var model = SetupDashboardModel.get();
            var view = model.settingsView();
            return view == null ? List.of() : view.settings().stream()
                .map(entry -> new Rule(entry.id(), model.settingsDraft().value(entry), entry.mapDefaultInputValue())).toList();
        }
        var settings = ClientBookReferenceState.settingsForMatch(null);
        return settings == null ? List.of() : settings.entries().stream()
            .map(entry -> new Rule(entry.settingId(), entry.value(), entry.mapValue())).toList();
    }
    static List<Rule> changed(boolean editable) {
        return all(editable).stream().filter(Rule::changed)
            .sorted(Comparator.comparing(rule -> GameSettingCatalog.require(rule.id()).section())).toList();
    }

    void select(String id) {
        if (id != null && id.equals(selected)) return;
        cancel();
        selected = id;
    }
    boolean cancel() {
        boolean open = editing != null;
        editing = null;
        field = null;
        invalidInput = false;
        entered = false;
        return open;
    }
    boolean submit() {
        if (editing == null) return false;
        String value = RuleValueText.typed(editing, field.getValue());
        if (GameSettingWidgetFactory.validInput(GameSettingCatalog.require(editing), value)) {
            set(editing, value);
            cancel();
        } else invalidInput = true;
        return true;
    }
    private static void set(String id, String value) {
        var rule = all(true).stream().filter(entry -> entry.id().equals(id)).findFirst().orElse(null);
        if (rule == null || RuleValueText.same(id, rule.value(), value)) return;
        var draft = SetupDashboardModel.get().settingsDraft();
        if (RuleValueText.same(id, value, rule.mapValue())) draft.reset(id);
        else draft.edit(id, value);
    }
    static void undo(String id) {
        var model = SetupDashboardModel.get();
        if (model.held().contains(id)) model.discardSetting(id);
        else model.settingsDraft().reset(id);
    }

    void rows(BookUi ui, UiRect page, int top, List<Rule> rules) {
        // Leaving the field keeps a valid value, like pressing Enter.
        if (field != null && field.isFocused()) entered = true;
        else if (field != null && entered) {
            submit();
            cancel();
        }
        if (selected == null || rules.stream().noneMatch(rule -> rule.id().equals(selected))) select(rules.isEmpty() ? null : rules.getFirst().id());
        for (int i = 0; i < rules.size(); i++) row(ui, page, top + i * ROW, rules.get(i));
    }

    private void row(BookUi ui, UiRect page, int y, Rule rule) {
        String id = rule.id();
        boolean marked = id.equals(selected);
        if (marked) ui.fill(page.left() - 4, y - 3, page.right() + 4, y + 11, BookUi.MARK);
        Component value = RuleValueText.value(id, rule.value());
        if (rule.changed()) value = BookUi.bold(value);
        var shown = value;
        int color = rule.changed() ? BookUi.RED : BookUi.INK, valueWidth = ui.font().width(shown);
        int column = editable ? Math.max(46, valueWidth + 22) : valueWidth;
        int nameWidth = page.width() - column - 5;
        var name = RuleValueText.name(id);
        String label = ui.fit(name, nameWidth);
        ui.hit("rule/" + id, new UiRect(page.left(), y - 2, page.left() + nameWidth, y + 11), name.copy().append(": ").append(shown), true,
            label.equals(name.getString()) ? null : name, () -> select(id),
            (graphics, hovered) -> graphics.text(ui.font(), label, page.left(), y, hovered && !marked ? BookUi.RED : BookUi.INK, false));
        if (!editable) {
            ui.right(page.right(), y, shown, color);
            return;
        }

        int left = page.right() - column, center = left + column / 2;
        if (id.equals(editing)) {
            field = ui.field("rule_value", new UiRect(left, y - 4, page.right(), y + 12), name, 32, box -> {
                box.setValue(RuleValueText.value(id, rule.value()).getString().replaceFirst("x$", ""));
                box.moveCursorToEnd(false);
            });
            return;
        }
        step(ui, id, left, y, "<", false, rule);
        step(ui, id, page.right() - 6, y, ">", true, rule);
        boolean typeable = RuleValueText.typeable(id);
        ui.hit("value/" + id, new UiRect(left + 9, y - 2, page.right() - 9, y + 11), name.copy().append(": ").append(shown), true, null, () -> {
            select(id);
            if (typeable) editing = id;
            else set(id, RuleValueText.step(id, rule.value(), true));
        }, (graphics, hovered) -> {
            int x = center - valueWidth / 2;
            graphics.text(ui.font(), shown, x, y, color, false);
            if (hovered) graphics.fill(x, y + 9, x + valueWidth - 1, y + 10, color);
        });
    }

    private void step(BookUi ui, String id, int x, int y, String arrow, boolean up, Rule rule) {
        ui.hit((up ? "more/" : "less/") + id, new UiRect(x - 2, y - 2, x + 8, y + 11), Component.literal(arrow + " ").append(RuleValueText.name(id)), true, null, () -> {
            select(id);
            set(id, RuleValueText.step(id, rule.value(), up));
        }, (graphics, hovered) -> graphics.text(ui.font(), arrow, x, y, hovered ? BookUi.INK : BookUi.RED, false));
    }

    /** Explains the selected rule in a fixed space above the page arrows. */
    void help(BookUi ui, UiRect page, int top, int bottom, List<Rule> rules) {
        var rule = rules.stream().filter(entry -> entry.id().equals(selected)).findFirst().orElse(null);
        ui.rule(page, top);
        if (rule == null) return;
        var model = SetupDashboardModel.get();
        boolean held = editable && model.held().contains(rule.id()) && model.error() != null;
        int lines = Math.max(1, (bottom - 13 - (top + 5)) / 10);
        ui.wrapped(page.left(), top + 5, page.width(), lines, invalidInput ? Component.translatable("screen.veiled.game_settings.invalid_value")
            : held ? model.error() : RuleValueText.help(rule.id()), held || invalidInput ? BookUi.RED : BookUi.INK);

        int right = page.right();
        if (editable && rule.changed()) right = ui.linkRight("undo_rule", right, bottom - 10, Component.translatable("lobby.veiled.rules.undo"), BookUi.RED,
            () -> undo(rule.id())) - 6;
        ui.text(page.left(), bottom - 10, right - page.left(), Component.translatable("lobby.veiled.rules.map_uses",
            RuleValueText.value(rule.id(), rule.mapValue())), BookUi.FADE);
    }
}
