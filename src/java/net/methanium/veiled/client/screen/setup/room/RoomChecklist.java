package net.methanium.veiled.client.screen.setup.room;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import net.methanium.veiled.client.hosting.ClientHostedMapProgress;
import net.methanium.veiled.client.hosting.ClientHostedMapSelection;
import net.methanium.veiled.client.screen.setup.dashboard.MatchSetupIssueText;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.setup.room.MatchSetupIssueView;
import net.methanium.veiled.network.view.setup.room.ReadyState;
import net.methanium.veiled.network.view.setup.room.RoomView;
import net.minecraft.network.chat.Component;

/** What stands between the host and the start of a match. */
final class RoomChecklist {
    enum Kind { FINE, WARNING, PROBLEM }
    record Entry(Kind kind, Component text, Component note, Component link, Runnable open) {
        Entry(Kind kind, Component text) { this(kind, text, null, null, null); }
    }

    private RoomChecklist() {}

    static List<Entry> of(PrivateRoomScreen screen, RoomView room, RoomPeople people) {
        var entries = new ArrayList<Entry>();
        var snapshot = ClientSetupSnapshotState.available();
        if (snapshot == null) return entries;

        long playing = people.all().stream().filter(person -> !person.gone && person.player != null && person.player.included()).count();
        long sitting = people.all().stream().filter(person -> !person.gone && person.player != null && !person.player.included()).count();
        if (playing > 0) entries.add(new Entry(Kind.FINE, sitting == 0 ? Component.translatable("lobby.veiled.start.players", playing)
            : Component.translatable("lobby.veiled.start.players_and_sitting", playing, sitting)));

        var issues = new ArrayList<>(snapshot.matchSetup().issues());
        for (var issue : room.startStatus().issues()) if (issues.stream().noneMatch(known -> known.code().equals(issue.code()))) issues.add(issue);
        issues.sort(java.util.Comparator.comparing(MatchSetupIssueView::severity));
        var map = room.privateRoom().filter(view -> !view.mapName().isEmpty()).orElse(null);
        boolean changingMap = ClientHostedMapProgress.active() || ClientHostedMapSelection.get().busy();
        if (changingMap) entries.add(new Entry(Kind.PROBLEM, Component.translatable("lobby.veiled.start.map_changing"), null,
            Component.translatable("lobby.veiled.start.see_map"), screen::showMaps));
        else if (map == null) entries.add(new Entry(Kind.PROBLEM, Component.translatable("lobby.veiled.start.no_map"), null,
            Component.translatable("lobby.veiled.start.choose_map"), screen::showMaps));
        else if (playing > map.mapCapacity()) entries.add(new Entry(Kind.PROBLEM, Component.translatable("lobby.veiled.start.map_too_small", map.mapName(), map.mapCapacity()),
            Component.translatable("lobby.veiled.start.too_many", playing - map.mapCapacity()), Component.translatable("lobby.veiled.start.change_map"), screen::showMaps));
        else entries.add(new Entry(Kind.FINE, Component.translatable("lobby.veiled.start.map_fits", map.mapName(), map.mapCapacity())));

        var model = SetupDashboardModel.get();
        boolean setupFine = true;
        if (!model.held().isEmpty() && model.error() != null) {
            String rule = model.held().iterator().next();
            entries.add(new Entry(Kind.PROBLEM, model.error(), Component.translatable("lobby.veiled.start.not_saved"),
                Component.translatable("lobby.veiled.start.see_rule"), () -> screen.showRule(rule)));
            setupFine = false;
        }
        var shown = new HashSet<String>();
        for (var issue : issues) {
            if (issue.code().equals("map.capacity.players") || issue.code().equals("map.selection.missing")
                    || changingMap && issue.code().startsWith("game.setup.")) continue;
            var text = issue.code().equals("roster.player_count") ? Component.translatable("lobby.veiled.roles.slots", issue.arguments().toArray())
                : MatchSetupIssueText.message(issue);
            if (!shown.add(text.getString())) continue;
            boolean error = issue.severity() == IssueSeverity.ERROR;
            setupFine = false;
            entries.add(issue(screen, issue, error ? Kind.PROBLEM : Kind.WARNING, text));
        }
        if (setupFine) entries.add(new Entry(Kind.FINE, Component.translatable("lobby.veiled.start.setup_fine")));

        var unready = people.all().stream().filter(person -> !person.gone && person.player != null && person.player.included()
            && person.player.online() && person.player.readiness() != ReadyState.READY).map(person -> person.name).toList();
        int unreadyCount = Math.max(unready.size(), room.roster().unready());
        if (unreadyCount > 0) entries.add(unreadyCount > 3 || unready.size() < unreadyCount
            ? new Entry(Kind.WARNING, Component.translatable("lobby.veiled.start.many_unready", unreadyCount), Component.translatable("lobby.veiled.start.catch_up"), null, null)
            : new Entry(Kind.WARNING, Component.translatable(unreadyCount == 1 ? "lobby.veiled.start.unready.one" : "lobby.veiled.start.unready.many", names(unready))));

        var offline = people.all().stream().filter(person -> !person.gone && person.player != null && person.player.included()
            && !person.player.online()).map(person -> person.name).toList();
        int offlineCount = Math.max(offline.size(), room.roster().offlineReservations());
        if (offlineCount > 0) entries.add(new Entry(Kind.WARNING, offlineCount > 3 || offline.size() < offlineCount
            ? Component.translatable("lobby.veiled.start.many_offline", offlineCount)
            : Component.translatable(offlineCount == 1 ? "lobby.veiled.start.offline.one" : "lobby.veiled.start.offline.many", names(offline))));
        return entries;
    }

    private static Entry issue(PrivateRoomScreen screen, MatchSetupIssueView issue, Kind kind, Component text) {
        if (issue.code().equals("roster.player_count")) return RoomRolesPage.suggestionFits()
            ? new Entry(kind, text, null, Component.translatable("lobby.veiled.roles.suggested"), RoomRolesPage::suggest)
            : new Entry(kind, text, RoomRolesPage.suggestionNeeds(), Component.translatable("lobby.veiled.start.see_roles"), screen::showRoles);
        return switch (issue.destination()) {
            case MAP_SELECTION -> new Entry(kind, text, null, Component.translatable("lobby.veiled.start.see_map"), screen::showMaps);
            case ROLES -> new Entry(kind, text, null, Component.translatable("lobby.veiled.start.see_roles"), screen::showRoles);
            case PRESET_SELECTION -> new Entry(kind, text, null, Component.translatable("lobby.veiled.start.see_presets"), screen::showPresets);
            case GAME_SETTING -> new Entry(kind, text, null, Component.translatable("lobby.veiled.start.see_rule"), () -> screen.showRule(issue.path()));
            case PARTICIPANTS, MAP_MAINTENANCE, RUNTIME, NONE -> new Entry(kind, text);
        };
    }

    static Component names(List<String> names) {
        var text = Component.empty();
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) text.append(i + 1 == names.size() ? Component.translatable("lobby.veiled.book.and") : Component.literal(", "));
            text.append(names.get(i));
        }
        return text;
    }
}
