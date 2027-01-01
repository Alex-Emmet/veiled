package net.methanium.veiled.client.screen.setup.room;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.settings.RuleValueText;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.network.payload.setup.snapshot.SetupPatch;
import net.minecraft.network.chat.Component;

final class RoomRulesPage implements RoomBookPage {
    private record Topic(String key, List<String> rules) {}
    private record Sheet(Topic topic, List<RoomRules.Rule> rules) {}
    /** Everyday rules first, fine-tuning last. */
    private static final List<Topic> TOPICS = List.of(
        new Topic("voting", List.of("configuredExecutionSlots", "deadYesVoteLimit", "maxNominationsByPlayer", "maxNominationsOfPlayer",
            "maxEarlyEndCallsByPlayer", "voterTurnMinTicks", "voterTurnMaxTicks")),
        new Topic("day_and_night", List.of("morningTicks", "freeDayTicks", "meetingPositioningTicks", "meetingTicks",
            "postNominationMinimumTicks", "returnHomeTicks", "nightMinimumTicks")),
        new Topic("trials", List.of("nominationReturnToSeatsTicks", "nominationDelayTicks", "defenderVoiceGain", "earlyEndVoteTicks",
            "executionPositioningTicks", "executionIntervalTicks")),
        new Topic("screen", List.of("locatorBarMode", "eventSplashTicks", "votingPopupTicks", "triggeredPromptTimeoutTicks",
            "positionCorrectionGraceTicks", "voterTurnStepTicks")),
        new Topic("ending", List.of("gameEndTicks", "matchEndResultHoldTicks", "matchEndTitleLeadTicks", "matchEndEntryGapTicks", "matchEndFinalHoldTicks")),
        new Topic("ending_voice", List.of("endClearCost", "endOuterCost", "endFarLowPassAlpha")));

    private final PrivateRoomScreen screen;
    private final boolean editable;
    private final RoomRules rules;
    private int page, changedPage;
    private boolean listing, armed;
    private String requested;

    RoomRulesPage(PrivateRoomScreen screen, boolean editable) {
        this.screen = screen;
        this.editable = editable;
        rules = new RoomRules(editable);
    }

    void show(String setting) {
        listing = false;
        requested = setting;
    }

    @Override public String arrows() { return "rules"; }
    @Override public boolean submit() { return rules.submit(); }
    @Override public boolean back() {
        if (rules.cancel()) return true;
        boolean open = listing;
        listing = false;
        return open;
    }

    @Override public void build(BookUi ui, UiRect area) {
        var all = RoomRules.all(editable);
        var changed = RoomRules.changed(editable);
        if (listing) {
            changes(ui, area, changed);
            return;
        }

        int ruleTop = area.top() + 19, bottom = BookLayout.footer(area) - 5;
        int helpTop = bottom - (area.height() < 190 ? 38 : 58);
        int perPage = Math.max(1, (helpTop - 2 - ruleTop) / RoomRules.ROW);
        var sheets = sheets(all, perPage);
        if (requested != null) {
            for (int i = 0; i < sheets.size(); i++)
                if (sheets.get(i).rules().stream().anyMatch(rule -> rule.id().equals(requested))) page = i;
            rules.select(requested);
            requested = null;
        }
        if (sheets.isEmpty()) {
            ui.text(area.left(), area.top(), area.width(), BookUi.bold(Component.translatable("screen.veiled.dashboard.rules")), BookUi.INK);
            ui.wrapped(area.left(), ruleTop, area.width(), 3, Component.translatable("lobby.veiled.rules.loading"), BookUi.FADE);
            return;
        }

        page = Math.min(page, sheets.size() - 1);
        var sheet = sheets.get(page);
        int right = area.right();
        if (!changed.isEmpty()) right = ui.linkRight("changed", right, area.top(), Component.translatable("lobby.veiled.rules.changed", changed.size()), BookUi.RED, () -> {
            listing = true;
            armed = false;
            changedPage = 0;
        }) - 6;
        ui.text(area.left(), area.top(), right - area.left(), BookUi.bold(Component.translatable("lobby.veiled.rules.topic." + sheet.topic().key())), BookUi.INK);
        ui.rule(area, area.top() + 12);
        rules.rows(ui, area, ruleTop, sheet.rules());
        rules.help(ui, area, helpTop, bottom, sheet.rules());
        ui.arrows("rules", area, page, sheets.size(), next -> {
            rules.select(null);
            page = next;
        });
    }

    private static List<Sheet> sheets(List<RoomRules.Rule> all, int perPage) {
        var byId = new java.util.HashMap<String, RoomRules.Rule>();
        for (var rule : all) byId.put(rule.id(), rule);
        var result = new ArrayList<Sheet>();
        for (var topic : TOPICS) {
            var rows = topic.rules().stream().map(byId::get).filter(java.util.Objects::nonNull).toList();
            for (int i = 0; i < rows.size(); i += perPage) result.add(new Sheet(topic, rows.subList(i, Math.min(rows.size(), i + perPage))));
        }
        return result;
    }

    private void changes(BookUi ui, UiRect area, List<RoomRules.Rule> changed) {
        ui.text(area.left(), area.top(), area.width(), BookUi.bold(Component.translatable("lobby.veiled.rules.changes")), BookUi.INK);
        ui.rule(area, area.top() + 12);
        int top = area.top() + 19, perPage = Math.max(1, (BookLayout.footer(area) - 18 - top) / RoomRules.ROW);
        int pages = Math.max(1, (changed.size() + perPage - 1) / perPage);
        changedPage = Math.min(changedPage, pages - 1);
        if (changed.isEmpty()) ui.wrapped(area.left(), top, area.width(), 3, Component.translatable("lobby.veiled.rules.none_changed"), BookUi.FADE);
        for (int i = changedPage * perPage; i < Math.min(changed.size(), (changedPage + 1) * perPage); i++) {
            var rule = changed.get(i);
            int y = top + (i - changedPage * perPage) * RoomRules.ROW, right = area.right();
            var values = RuleValueText.value(rule.id(), rule.mapValue()).copy().append(" > ").append(RuleValueText.value(rule.id(), rule.value()));
            if (editable) right = ui.linkRight("undo/" + rule.id(), right, y, ui.label("lobby.veiled.rules.undo",
                area.width() - ui.font().width(values) - 80, false), BookUi.FADE, () -> RoomRules.undo(rule.id())) - 6;
            ui.right(right, y, values, BookUi.RED);
            right -= ui.font().width(values) + 5;

            var owner = GameSettingCatalog.require(rule.id()).ownerRoleId();
            Component name = owner.<Component>map(role -> Component.translatable("lobby.veiled.rules.role_rule",
                Component.translatable("role.veiled." + role + ".name"), RuleValueText.name(rule.id()))).orElseGet(() -> RuleValueText.name(rule.id()));
            String label = ui.fit(name, right - area.left());
            ui.hit("changed/" + rule.id(), new UiRect(area.left(), y - 2, right, y + 11), name, true, label.equals(name.getString()) ? null : name,
                () -> screen.showRule(rule.id()), (graphics, hovered) ->
                    graphics.text(ui.font(), label, area.left(), y, hovered ? BookUi.RED : BookUi.INK, false));
        }

        int line = BookLayout.footer(area) - 13;
        ui.link("back", area.left(), line, Component.translatable("gui.veiled.back"), BookUi.FADE, this::back);
        if (editable && !changed.isEmpty()) ui.linkRight("undo_all", area.right(), line,
            armed ? Component.translatable("lobby.veiled.rules.undo_all_confirm") : ui.label("lobby.veiled.rules.undo_all", area.width() - 50, false), BookUi.RED, () -> {
                if (armed) SetupDashboardModel.get().stage(new SetupPatch(null, null, null, null, null, List.of(), true, List.of()));
                armed = !armed;
            });
        ui.arrows("rules", area, changedPage, pages, next -> changedPage = next);
    }
}
