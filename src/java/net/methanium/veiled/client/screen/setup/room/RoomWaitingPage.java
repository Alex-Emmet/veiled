package net.methanium.veiled.client.screen.setup.room;

import java.util.Locale;
import net.methanium.veiled.client.hosting.ClientHostedMapProgress;
import net.methanium.veiled.client.hosting.HostMapPage;
import net.methanium.veiled.client.hosting.MapPictures;
import net.methanium.veiled.client.panorama.ClientPanoramas;
import net.methanium.veiled.client.screen.setup.settings.RuleValueText;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.setup.ReadyReview;
import net.methanium.veiled.network.view.setup.room.ReadyState;
import net.methanium.veiled.network.view.setup.room.RoomStage;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** A guest's first page: the map, what changed since they were last ready, and the ready button. */
final class RoomWaitingPage implements RoomBookPage {
    private final PrivateRoomScreen screen;

    RoomWaitingPage(PrivateRoomScreen screen) { this.screen = screen; }

    static void picture(BookUi ui, UiRect area, String name) {
        ui.paint((graphics, hovered) -> HostMapPage.picture(ui, graphics, area, MapPictures.of(ClientPanoramas.roomReference()), name));
    }

    @Override public void build(BookUi ui, UiRect area) {
        var room = ClientRoomState.view();
        var lobby = room.privateRoom().orElse(null);
        String map = lobby == null ? "" : lobby.mapName(), host = lobby == null ? "" : lobby.ownerName();
        int footer = BookLayout.footer(area), pictureHeight = Math.clamp(area.height() - 150, 30, area.width() / 3);
        picture(ui, new UiRect(area.left(), area.top(), area.right(), area.top() + pictureHeight), map);
        int y = area.top() + pictureHeight + 4;
        var players = screen.people().all().stream().filter(person -> !person.gone && person.player != null && person.player.included()).toList();
        var facts = Component.translatable("lobby.veiled.guest.facts", players.size(), lobby == null ? 0 : lobby.mapCapacity());
        var name = BookUi.bold(map.isEmpty() ? Component.translatable("hosting.veiled.local.no_map") : Component.literal(map));
        if (ui.font().width(name) + ui.font().width(facts) + 5 > area.width())
            facts = Component.literal(players.size() + " / " + (lobby == null ? 0 : lobby.mapCapacity()));
        ui.right(area.right(), y, facts, BookUi.FADE);
        ui.text(area.left(), y, area.width() - ui.font().width(facts) - 5, name, BookUi.INK);
        y += 12;
        ui.rule(area, y);
        y += 8;

        var again = Component.translatable("lobby.veiled.guest.look_again");
        boolean narrow = ui.font().width(again) > area.width();
        int hintY = footer - (narrow ? 66 : 56), lines = Math.max(1, (hintY - 4 - (y + 13)) / 10);
        var player = Minecraft.getInstance().player;
        var own = player == null ? null : room.player(player.getUUID());
        var progress = ClientHostedMapProgress.status();
        var changes = ReadyReview.changes();
        boolean ready = own != null && own.readiness() == ReadyState.READY;
        Component title, text = null;
        boolean look = false;
        int titleColor = BookUi.INK;
        if (room.stage() != RoomStage.WAITING) {
            title = Component.translatable("lobby.veiled.stage." + room.stage().name().toLowerCase(Locale.ROOT));
            if (room.stage() == RoomStage.MATCH_ACTIVE) text = Component.translatable("lobby.veiled.guest.match_running");
        } else if (progress != null) {
            title = ui.label("lobby.veiled.guest.changing_map", area.width(), true, host);
            ui.text(area.left(), y + 13, area.width(), progress.text(), BookUi.INK);
            ui.progress(area, y + 25, progress.fraction());
            ui.wrapped(area.left(), y + 35, area.width(), Math.max(1, (footer - 44 - (y + 35)) / 10), Component.translatable("lobby.veiled.guest.no_download"), BookUi.FADE);
        } else if (own == null || !own.included()) {
            title = Component.translatable("lobby.veiled.guest.sitting_out");
            text = Component.translatable("lobby.veiled.guest.sitting_out.help", host);
        } else if (ready) {
            title = Component.translatable("lobby.veiled.guest.ready");
            titleColor = BookUi.GREEN;
            var missing = players.stream().filter(person -> person.player.online() && person.player.readiness() != ReadyState.READY).map(person -> person.name).toList();
            text = missing.isEmpty() ? Component.translatable("lobby.veiled.guest.everyone_ready", host)
                : Component.translatable("lobby.veiled.guest.waiting_for", missing.size() <= 3 ? RoomChecklist.names(missing)
                    : Component.translatable("lobby.veiled.guest.and_more", missing.get(0), missing.get(1), missing.size() - 2), host);
        } else if (!changes.isEmpty()) {
            title = ui.label("lobby.veiled.guest.changed", area.width(), true, host);
            look = true;
            changes(ui, area, y + 13, lines, changes);
        } else if (ReadyReview.everReady()) {
            title = Component.translatable("lobby.veiled.guest.players_changed");
            text = Component.translatable("lobby.veiled.guest.players_changed.help");
        } else {
            title = Component.translatable("lobby.veiled.guest.not_ready");
            text = Component.translatable("lobby.veiled.guest.not_ready.help", host);
        }
        ui.text(area.left(), y, area.width(), BookUi.bold(title), titleColor);
        if (text != null) ui.wrapped(area.left(), y + 13, area.width(), lines, text, BookUi.INK);

        var feedback = ClientRoomState.readyFeedback();
        if (feedback != null) ui.center(area, footer - 56, Component.translatable("lobby.veiled.guest.ready_failed"), BookUi.RED);
        else if (look && narrow) ui.wrapped(area.left(), hintY, area.width(), 2, again, BookUi.FADE);
        else if (look) ui.center(area, hintY, again, BookUi.FADE);
        ui.button("ready", new UiRect(area.left(), footer - 42, area.right(), footer - 22), Component.translatable(ClientRoomState.readyPending()
            ? "screen.veiled.room.retry_ready" : ready ? "lobby.veiled.guest.unready_button" : "lobby.veiled.guest.ready_button"),
            own != null && own.maySetReady() && progress == null, null, () -> ClientRoomState.setReady(!ready));
        ui.link("leave", area.left(), area.bottom() - 12, Component.translatable("lobby.veiled.letter.leave"), BookUi.FADE, screen::askToLeave);
        net.methanium.veiled.client.onboarding.OnboardingExposure.roomTopic(screen, "room.readiness", room.readyToken());
    }

    private static void changes(BookUi ui, UiRect area, int y, int lines, ReadyReview.Changes changes) {
        int total = changes.rules().size() + (changes.map() == null ? 0 : 1), shown = total <= lines ? total : lines - 1, line = 0;
        if (changes.map() != null && shown > 0) {
            var label = Component.translatable("screen.veiled.dashboard.map");
            ui.text(area.left(), y, label, BookUi.INK);
            String name = ui.fit(Component.literal(changes.map()), area.width() - ui.font().width(label) - 8);
            ui.right(area.right(), y, Component.literal(name), BookUi.RED);
            line++;
        }
        for (var change : changes.rules()) {
            if (line >= shown) break;
            var values = RuleValueText.value(change.setting(), change.before()).copy().append(" > ").append(RuleValueText.value(change.setting(), change.after()));
            ui.right(area.right(), y + line * 10, values, BookUi.RED);
            ui.text(area.left(), y + line * 10, area.width() - ui.font().width(values) - 6, RuleValueText.name(change.setting()), BookUi.INK);
            line++;
        }
        if (total > shown) ui.text(area.left(), y + shown * 10, Component.translatable("lobby.veiled.guest.more_changes", total - shown), BookUi.FADE);
    }
}
