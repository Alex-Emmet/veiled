package net.methanium.veiled.client.screen.setup.room;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.methanium.veiled.client.presentation.VeiledRoleText;
import net.methanium.veiled.client.screen.book.reference.RoleBookText;
import net.methanium.veiled.client.screen.book.reference.RoleBookTextRenderer;
import net.methanium.veiled.client.screen.book.workspace.LetterModelFactory;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.roster.RolePickerSearch;
import net.methanium.veiled.client.screen.setup.roster.RosterEntryPresentation;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.client.setup.ClientSetupOperations;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.client.setup.RoleSetupIssueText;
import net.methanium.veiled.client.setup.RosterDraftActions;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.network.payload.setup.roster.ApplyRosterPresetPayload;
import net.methanium.veiled.network.payload.setup.roster.RolePoolOperation;
import net.methanium.veiled.network.payload.setup.roster.RolePoolOperationPayload;
import net.methanium.veiled.network.payload.setup.snapshot.ApplyMatchPresetPayload;
import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;
import net.methanium.veiled.network.view.setup.roster.RoleSetupEntryView;
import net.methanium.veiled.network.view.setup.roster.RosterPresetOptionView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

final class RoomRolesPage implements RoomBookPage {
    /** Enabled is null for guests, who only see the roles that can appear. */
    private record Role(RolePublicView role, Boolean enabled, boolean impossible, boolean guaranteed) {}
    private record Sheet(RoleArchetype archetype, List<Role> roles) {}
    private enum View { LIST, ROLE, PRESETS }
    private static final int ROLE_ROW = 13;

    private final PrivateRoomScreen screen;
    private final boolean editable;
    private final RoomRules rules;
    private View view = View.LIST;
    private String shown;
    private int page, rolePage, presetPage;
    private EditBox search;
    private boolean searching, armed, showRules;

    RoomRolesPage(PrivateRoomScreen screen, boolean editable) {
        this.screen = screen;
        this.editable = editable;
        rules = new RoomRules(editable);
    }

    void showRole(String id) {
        view = View.ROLE;
        shown = id;
        rolePage = 0;
        rules.select(null);
    }
    void showRule(String setting) {
        showRole(GameSettingCatalog.require(setting).ownerRoleId().orElseThrow());
        rules.select(setting);
        showRules = true;
    }
    void showPresets() { view = View.PRESETS; }

    @Override public String arrows() { return "roles"; }
    @Override public boolean submit() { return view == View.ROLE && rules.submit(); }
    @Override public boolean back() {
        if (view == View.ROLE && rules.cancel()) return true;
        if (view != View.LIST) {
            view = View.LIST;
            return true;
        }
        if (!searching) return false;
        searching = false;
        search = null;
        page = 0;
        return true;
    }

    @Override public void build(BookUi ui, UiRect area) {
        switch (view) {
            case LIST -> list(ui, area);
            case ROLE -> role(ui, area);
            case PRESETS -> presets(ui, area);
        }
    }

    private List<Role> roles() {
        if (editable) {
            var model = SetupDashboardModel.get();
            var roster = model.rosterView();
            return roster == null ? List.of() : roster.roles().stream().map(entry -> new Role(entry.role(), model.enabled(entry),
                model.enabled(entry) && entry.impossible() && RosterEntryPresentation.validationCurrent(model), entry.guaranteed())).toList();
        }
        var book = ClientBookReferenceState.viewForMatch(null);
        if (book == null) return List.of();
        var available = Set.copyOf(book.availableRoleIds());
        var guaranteed = Set.copyOf(book.guaranteedRoleIds());
        return book.roles().stream().filter(role -> available.contains(role.id()))
            .map(role -> new Role(role, null, false, guaranteed.contains(role.id()))).toList();
    }
    private int count(RoleArchetype archetype) {
        if (editable) return SetupDashboardModel.get().count(archetype);
        var book = ClientBookReferenceState.viewForMatch(null);
        var roster = book == null ? null : book.baseRoster();
        return roster == null ? 0 : switch (archetype) {
            case VILLAGER -> roster.villagers();
            case BURDENER -> roster.burdeners();
            case ACCOMPLICE -> roster.accomplices();
            case INSTIGATOR -> roster.instigators();
            case NEUTRAL -> roster.neutrals();
        };
    }
    private static int color(RoleArchetype archetype) {
        return switch (archetype) {
            case VILLAGER -> 0xFF2F8F88;
            case BURDENER -> 0xFFB98A12;
            case ACCOMPLICE -> 0xFFD2453F;
            case INSTIGATOR -> 0xFF8E1F17;
            case NEUTRAL -> 0xFF6B6B6B;
        };
    }

    private void list(BookUi ui, UiRect area) {
        boolean tight = area.height() < 190;
        var all = roles();
        int right = area.right();
        right = editable ? ui.linkRight("presets", right, area.top(), Component.translatable("screen.veiled.dashboard.presets"), BookUi.RED, this::showPresets) - 6
            : ui.linkRight("role_book", right, area.top(), Component.translatable("lobby.veiled.roles.book"), BookUi.RED, screen::showBook) - 6;
        ui.text(area.left(), area.top(), right - area.left(), BookUi.bold(Component.translatable("screen.veiled.dashboard.roles")), BookUi.INK);
        int slots = Arrays.stream(RoleArchetype.values()).mapToInt(this::count).sum();
        var roster = editable ? SetupDashboardModel.get().rosterView() : null;
        int y = area.top() + 12;
        if (!tight) {
            if (slots == 0 && suggestionFits()) ui.link("suggested", area.left(), y, ui.label("lobby.veiled.roles.suggested", area.width(), false), BookUi.RED, RoomRolesPage::suggest);
            else ui.text(area.left(), y, area.width(), editable ? Component.translatable("lobby.veiled.roles.slots", slots, roster == null ? 0 : roster.playerCount())
                : Component.translatable("lobby.veiled.roles.for_players", slots), BookUi.FADE);
            y += 12;
        }
        ui.rule(area, y);
        y += 5;

        int archetypeRow = tight ? 11 : 12;
        int listTop = y + RoleArchetype.values().length * archetypeRow + 3 + 5 + 12;
        int perPage = Math.max(1, (BookLayout.footer(area) - 3 - listTop) / ROLE_ROW);
        var sheets = sheets(all, perPage);
        page = Math.min(page, sheets.size() - 1);
        var sheet = sheets.get(page);
        for (var archetype : RoleArchetype.values()) {
            archetype(ui, area, y, archetype, !searching && archetype == sheet.archetype(), sheets);
            y += archetypeRow;
        }
        y += 2;
        ui.rule(area, y);
        y += 5;

        if (searching) {
            search = ui.field("role_search", new UiRect(area.left(), y - 3, area.right() - 40, y + 11), Component.translatable("screen.veiled.setup.search_roles"), 80,
                field -> field.setHint(Component.translatable("screen.veiled.setup.search_roles")));
            ui.linkRight("search_done", area.right(), y, Component.translatable("gui.done"), BookUi.RED, this::back);
        } else {
            int searchLeft = ui.linkRight("search", area.right(), y, Component.translatable("lobby.veiled.roles.search"), BookUi.RED, () -> searching = true);
            String archetype = sheet.archetype().name().toLowerCase(Locale.ROOT);
            var heading = BookUi.bold(Component.translatable("lobby.veiled.roles.can_appear." + archetype));
            int width = searchLeft - area.left() - 6;
            ui.text(area.left(), y, width, ui.font().width(heading) <= width ? heading : BookUi.bold(Component.translatable("lobby.veiled.roles." + archetype)), BookUi.INK);
        }
        for (int i = 0; i < sheet.roles().size(); i++) role(ui, area, listTop + i * ROLE_ROW, sheet.roles().get(i));
        if (sheet.roles().isEmpty()) ui.text(area.left(), listTop, area.width(), Component.translatable(
            all.isEmpty() ? "lobby.veiled.rules.loading" : "lobby.veiled.roles.none"), BookUi.FADE);
        ui.arrows("roles", area, page, sheets.size(), next -> page = next);
    }

    private List<Sheet> sheets(List<Role> all, int perPage) {
        var byId = all.stream().collect(Collectors.toMap(role -> role.role().id(), Function.identity()));
        var sorted = RolePickerSearch.filter(all.stream().map(Role::role).toList(), searching && search != null ? search.getValue() : "",
            role -> VeiledRoleText.roleName(role).getString()).stream().map(role -> byId.get(role.id())).toList();
        var result = new ArrayList<Sheet>();
        for (var archetype : RoleArchetype.values()) {
            var rows = searching ? archetype.ordinal() == 0 ? sorted : List.<Role>of()
                : sorted.stream().filter(role -> role.role().archetype().equals(archetype.name())).toList();
            if (searching && archetype.ordinal() > 0) break;
            for (int i = 0; i == 0 || i < rows.size(); i += perPage)
                result.add(new Sheet(archetype, rows.subList(i, Math.min(rows.size(), i + perPage))));
        }
        return result;
    }

    private void archetype(BookUi ui, UiRect area, int y, RoleArchetype archetype, boolean marked, List<Sheet> sheets) {
        String id = archetype.name().toLowerCase(Locale.ROOT);
        var name = Component.translatable("lobby.veiled.roles." + id);
        int column = area.right() - (editable ? 43 : 14), count = count(archetype);
        ui.hit("archetype/" + id, new UiRect(area.left(), y - 1, column, y + 10), name.copy().append(": " + count), true, null, () -> {
            searching = false;
            search = null;
            for (int i = sheets.size() - 1; i >= 0; i--) if (sheets.get(i).archetype() == archetype) page = i;
        }, (graphics, hovered) -> {
            graphics.fill(area.left() + 1, y + 1, area.left() + 6, y + 7, color(archetype));
            graphics.text(ui.font(), name, area.left() + 11, y, hovered ? BookUi.RED : BookUi.INK, false);
            if (marked) graphics.fill(area.left() + 11, y + 9, area.left() + 10 + ui.font().width(name), y + 10, color(archetype));
        });
        var shown = BookUi.bold(Component.literal(Integer.toString(count)));
        if (!editable) {
            ui.right(area.right(), y, shown, BookUi.INK);
            return;
        }
        ui.text(area.right() - 20 - ui.font().width(shown) / 2, y, shown, BookUi.INK);
        for (int delta : new int[] {-1, 1}) {
            int x = delta < 0 ? area.right() - 40 : area.right() - 6;
            var model = SetupDashboardModel.get();
            var blocked = RosterDraftActions.countBlockedReason(model, archetype, delta);
            var label = Component.translatable(delta < 0 ? "screen.veiled.roster.decrease" : "screen.veiled.roster.increase",
                Component.translatable("archetype.veiled." + id));
            ui.hit("count/" + id + "/" + delta, new UiRect(x - 2, y - 1, x + 8, y + 10), label, blocked == null, blocked,
                () -> RosterDraftActions.changeCount(model, archetype, delta), (graphics, hovered) -> graphics.text(ui.font(), delta < 0 ? "<" : ">", x, y,
                    blocked != null ? BookUi.RULE : hovered ? BookUi.INK : BookUi.RED, false));
        }
    }

    private void role(BookUi ui, UiRect area, int y, Role entry) {
        var role = entry.role();
        String id = role.id();
        int x = area.left() + 2;
        if (entry.enabled() != null) {
            boolean enabled = entry.enabled();
            ui.hit("enable/" + id, new UiRect(x - 2, y - 1, x + 9, y + 10), net.minecraft.network.chat.CommonComponents.optionStatus(
                Component.translatable(role.name()), enabled), true, Component.translatable(enabled ? "tooltip.veiled.roster.role.disable"
                    : "tooltip.veiled.roster.role.enable"), () -> RosterDraftActions.toggleRole(SetupDashboardModel.get(), id),
                (graphics, hovered) -> BookUi.box(graphics, x, y, enabled, true));
        } else ui.fill(x + 1, y + 2, x + 5, y + 6, color(RoleArchetype.valueOf(role.archetype())));

        int right = area.right();
        if (entry.impossible() || entry.guaranteed() && !Boolean.FALSE.equals(entry.enabled())) {
            var mark = Component.translatable(entry.impossible() ? "lobby.veiled.roles.cannot_appear" : "lobby.veiled.roles.always");
            ui.right(right, y, mark, entry.impossible() ? BookUi.AMBER : BookUi.FADE);
            right -= ui.font().width(mark) + 5;
        }
        var name = Component.translatable(role.name());
        String label = ui.fit(name, right - x - 11);
        ui.hit("role/" + id, new UiRect(x + 11, y - 1, x + 11 + ui.font().width(label), y + 10), name, true,
            Component.translatable("tooltip.veiled.role.open"), () -> showRole(id), (graphics, hovered) -> {
                graphics.text(ui.font(), label, x + 11, y, Boolean.FALSE.equals(entry.enabled()) ? BookUi.FADE : BookUi.INK, false);
                if (hovered) graphics.fill(x + 11, y + 9, x + 10 + ui.font().width(label), y + 10, BookUi.INK);
            });
    }

    private void role(BookUi ui, UiRect area) {
        var entry = editable ? RosterDraftActions.entry(SetupDashboardModel.get(), shown) : null;
        var role = entry != null ? entry.role() : ClientBookReferenceState.role(null, shown).orElse(null);
        if (role == null) {
            view = View.LIST;
            list(ui, area);
            return;
        }

        int width = area.width();
        ui.text(area.left(), area.top(), width, BookUi.bold(Component.translatable(role.name())), color(RoleArchetype.valueOf(role.archetype())));
        ui.text(area.left(), area.top() + 11, width, Component.empty().append(VeiledRoleText.archetype(role).withStyle(style -> style.withColor(BookUi.FADE)))
            .append(" · ").append(VeiledRoleText.team(role).withStyle(style -> style.withColor(BookUi.FADE))), BookUi.FADE);
        int top = area.top() + 24;
        ui.rule(area, top - 2);
        if (entry != null) {
            boolean enabled = SetupDashboardModel.get().enabled(entry);
            ui.tick("role_enabled", new UiRect(area.left() - 2, top + 2, area.right(), top + 13), ui.label("lobby.veiled.roles.enabled", area.width() - 13, false), enabled, true,
                null, () -> RosterDraftActions.toggleRole(SetupDashboardModel.get(), role.id()));
            top += 16;
        } else top += 4;

        var lines = text(ui, role, entry, width);
        var own = editable ? RoomRules.all(true).stream().filter(rule -> GameSettingCatalog.require(rule.id()).ownerRoleId().filter(role.id()::equals).isPresent()).toList()
            : List.<RoomRules.Rule>of();
        int bottom = BookLayout.footer(area) - 5, helpHeight = area.height() < 190 ? 38 : 48;
        int rulesHeight = own.isEmpty() ? 0 : 14 + own.size() * RoomRules.ROW + helpHeight;
        int lineHeight = ui.font().lineHeight, capacity = Math.max(1, (bottom - top) / lineHeight);
        boolean together = lines.size() * lineHeight + rulesHeight <= bottom - top;
        int textPages = Math.max(1, (lines.size() + capacity - 1) / capacity), pages = textPages + (own.isEmpty() || together ? 0 : 1);
        if (showRules) rolePage = pages - 1;
        showRules = false;
        rolePage = Math.min(rolePage, pages - 1);
        if (rolePage < textPages) lines(ui, area, top, lines.subList(rolePage * capacity, Math.min(lines.size(), (rolePage + 1) * capacity)));
        if (!own.isEmpty() && (together || rolePage == textPages)) {
            int helpTop = bottom - helpHeight, rowsTop = helpTop - own.size() * RoomRules.ROW;
            ui.text(area.left(), rowsTop - 12, width, BookUi.bold(Component.translatable("screen.veiled.dashboard.rules")), BookUi.INK);
            rules.rows(ui, area, rowsTop + 2, own);
            rules.help(ui, area, helpTop, bottom, own);
        }
        if (pages > 1) ui.arrows("roles", area, rolePage, pages, next -> rolePage = next);
        else ui.link("back", area.left(), area.bottom() - 10, Component.translatable("gui.veiled.back"), BookUi.FADE, this::back);
    }

    private static List<FormattedCharSequence> text(BookUi ui, RolePublicView role, RoleSetupEntryView entry, int width) {
        var font = ui.font();
        var lines = new ArrayList<FormattedCharSequence>();
        var model = SetupDashboardModel.get();
        if (entry != null && entry.impossible() && model.enabled(entry) && RosterEntryPresentation.validationCurrent(model))
            for (var issue : model.rosterView().issues()) if (issue.affectedPublicRoleIds().contains(role.id()))
                lines.addAll(font.split(paper(RoleSetupIssueText.message(issue), BookUi.AMBER), width));
        lines.addAll(font.split(paper(VeiledRoleText.timing(role), BookUi.INK), width));
        lines.addAll(font.split(RoleBookText.translated(role.ability()), width));
        lines.addAll(font.split(paper(BookUi.bold(Component.translatable("screen.veiled.role.after_death")), BookUi.INK), width));
        lines.addAll(font.split(RoleBookText.translated(role.afterDeath()), width));
        var book = entry == null ? ClientBookReferenceState.viewForMatch(null) : null;
        if (book != null) for (var rule : LetterModelFactory.roleRules(book, role.id())) lines.addAll(font.split(paper(rule, BookUi.INK), width));
        return lines;
    }
    private static RosterPresetOptionView suggestion() {
        var roster = SetupDashboardModel.get().rosterView();
        return roster == null ? null : roster.presets().stream().filter(preset -> preset.id().equals("auto_standard")).findFirst().orElse(null);
    }
    static boolean suggestionFits() {
        var model = SetupDashboardModel.get();
        var suggestion = suggestion();
        return suggestion != null && suggestion.supportsCurrentPlayerCount() && model.editBlockedReason() == null && !model.busy();
    }
    /** From how many players there are suggested roles, or null when too few is not the problem. */
    static Component suggestionNeeds() {
        var suggestion = suggestion();
        if (suggestion == null || suggestion.supportedPlayerCounts().isEmpty()) return null;
        int fewest = suggestion.supportedPlayerCounts().getFirst();
        return SetupDashboardModel.get().rosterView().playerCount() >= fewest ? null : Component.translatable("lobby.veiled.roles.suggested.needs", fewest);
    }
    static void suggest() { ClientSetupOperations.send(new ApplyRosterPresetPayload("auto_standard")); }

    private static Component paper(Component text, int color) { return text.copy().withStyle(style -> style.withColor(color & 0xFFFFFF).withoutShadow()); }

    private void lines(BookUi ui, UiRect area, int top, List<FormattedCharSequence> lines) {
        int height = ui.font().lineHeight;
        ui.hit("role_text", new UiRect(area.left(), top, area.right(), top + lines.size() * height), Component.translatable("screen.veiled.role.ability"), true, null, () -> {
            var client = Minecraft.getInstance();
            double x = client.mouseHandler.getScaledXPos(client.getWindow()) - area.left(), y = client.mouseHandler.getScaledYPos(client.getWindow()) - top;
            String link = linkAt(ui, lines, x, (int) y / height);
            if (link == null) return;
            if (link.startsWith("role:")) showRole(link.substring(5));
            else if (link.startsWith("term:")) RoomNavigation.openTerm(screen, link.substring(5));
        }, (graphics, hovered) -> RoleBookTextRenderer.drawLines(graphics, ui.font(), lines, area.left(), top));
    }
    private static String linkAt(BookUi ui, List<FormattedCharSequence> lines, double x, int line) {
        if (line < 0 || line >= lines.size() || x < 0) return null;
        int[] cursor = {0};
        String[] link = {null};
        lines.get(line).accept((index, style, codePoint) -> {
            cursor[0] += ui.font().width(FormattedCharSequence.codepoint(codePoint, style));
            if (x >= cursor[0]) return true;
            link[0] = style.getInsertion();
            return false;
        });
        return link[0];
    }

    private record Preset(String key, Component name, Component help, boolean active, Runnable apply) {}

    private void presets(BookUi ui, UiRect area) {
        ui.text(area.left(), area.top(), area.width(), BookUi.bold(Component.translatable("screen.veiled.dashboard.presets")), BookUi.INK);
        ui.rule(area, area.top() + 12);
        var model = SetupDashboardModel.get();
        boolean ready = model.editBlockedReason() == null && !model.busy();
        var rows = new ArrayList<Preset>();
        var roster = model.rosterView();
        if (roster != null) for (var preset : roster.presets()) {
            String key = "preset.veiled." + preset.id();
            var help = Language.getInstance().has(key + ".description") ? Component.translatable(key + ".description") : null;
            rows.add(new Preset("roster/" + preset.id(), Component.translatable(key + ".name"), preset.supportsCurrentPlayerCount() ? help
                : Component.translatable("screen.veiled.setup.preset_counts", preset.supportedPlayerCounts().stream().map(Object::toString).collect(Collectors.joining(", "))),
                ready && preset.supportsCurrentPlayerCount(), () -> ClientSetupOperations.send(new ApplyRosterPresetPayload(preset.id()))));
        }
        var snapshot = ClientSetupSnapshotState.available();
        if (snapshot != null) for (var preset : snapshot.matchPresets()) {
            Component help = preset.applicable() ? Component.translatable("screen.veiled.setup.match_preset_help") : Component.translatable(preset.errorKey());
            rows.add(new Preset("match/" + preset.id(), Component.translatable("lobby.veiled.roles.full_preset", preset.id()), help,
                ready && preset.applicable(), () -> ClientSetupOperations.send(new ApplyMatchPresetPayload(preset.id()))));
        }

        int top = area.top() + 18, bottom = BookLayout.footer(area) - 33;
        int perPage = Math.max(1, (bottom - top) / 23), pages = Math.max(1, (rows.size() + perPage - 1) / perPage);
        presetPage = Math.min(presetPage, pages - 1);
        for (int i = presetPage * perPage; i < Math.min(rows.size(), (presetPage + 1) * perPage); i++) {
            var row = rows.get(i);
            int y = top + (i - presetPage * perPage) * 23;
            ui.button("preset/" + row.key(), new UiRect(area.left(), y, area.right(), y + 20), row.name(), row.active(), row.help(), row.apply());
        }

        int y = BookLayout.footer(area) - 28;
        ui.link("enable_all", area.left(), y, Component.translatable("lobby.veiled.roles.enable_all"), BookUi.RED, () -> pool(RolePoolOperation.ENABLE_ALL));
        ui.linkRight("disable_all", area.right(), y, Component.translatable(armed ? "lobby.veiled.roles.disable_all_confirm" : "lobby.veiled.roles.disable_all"), BookUi.RED, () -> {
            if (armed) pool(RolePoolOperation.DISABLE_ALL);
            armed = !armed;
        });
        ui.link("back", area.left(), y + 14, Component.translatable("gui.veiled.back"), BookUi.FADE, this::back);
        if (model.canUndoPreset()) ui.linkRight("undo_preset", area.right(), y + 14, Component.translatable("screen.veiled.room.undo_preset"), BookUi.RED, model::undoPreset);
        ui.arrows("roles", area, presetPage, pages, next -> presetPage = next);
    }
    private static void pool(RolePoolOperation operation) { ClientSetupOperations.send(new RolePoolOperationPayload(operation)); }
}
