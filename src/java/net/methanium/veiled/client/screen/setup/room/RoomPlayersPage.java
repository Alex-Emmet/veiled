package net.methanium.veiled.client.screen.setup.room;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.hosting.admission.HostAccessModel;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.connection.JoinState;
import net.methanium.veiled.network.payload.setup.room.SetLobbyParticipantStatePayload;
import net.methanium.veiled.network.view.setup.room.ReadyState;
import net.methanium.veiled.network.view.setup.room.RoomStage;
import net.methanium.veiled.network.view.setup.room.RoomView;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

final class RoomPlayersPage {
    private static final int ROW = 13, FACE = 10;
    private final RoomPeople people = new RoomPeople();
    private int page, rows = 1;

    RoomPeople people() { return people; }
    void turned() { people.forgetGone(); }

    void build(BookUi ui, UiRect area, RoomView room, HostAccessModel access) {
        var summary = access == null ? null : access.summary();
        people.update(room, summary == null ? List.of() : summary.requests());

        var owner = room.privateRoom().orElse(null);
        boolean hosting = room.capabilities().manageSharing();
        int requests = people.requests();
        String count = Integer.toString(room.roster().size());
        if (hosting) {
            var title = BookUi.bold(Component.translatable("lobby.veiled.book.players"));
            ui.text(area.left(), area.top(), title, BookUi.INK);
            ui.text(area.left() + ui.font().width(title) + 5, area.top(), Component.literal(count), BookUi.FADE);
            if (requests > 0) ui.linkRight("requests", area.right(), area.top(), Component.translatable(requests == 1
                ? "lobby.veiled.book.wants_in.one" : "lobby.veiled.book.wants_in.many", requests), BookUi.RED, this::showRequest);
        } else {
            int titleWidth = area.width() - ui.font().width(count) - 6;
            ui.text(area.left(), area.top(), titleWidth, BookUi.bold(owner == null ? Component.translatable("screen.veiled.private_room")
                : Component.translatable("lobby.veiled.book.title", owner.ownerName())), BookUi.INK);
            ui.right(area.right(), area.top(), Component.literal(count), BookUi.FADE);
        }
        ui.rule(area, area.top() + 12);

        int top = area.top() + 16;
        rows = Math.max(1, (BookLayout.footer(area) - 2 - top) / ROW);
        var all = people.all();
        int pages = Math.max(1, (all.size() + rows - 1) / rows);
        page = Math.min(page, pages - 1);
        for (int i = page * rows; i < Math.min(all.size(), (page + 1) * rows); i++)
            row(ui, area, top + (i - page * rows) * ROW, all.get(i), room, access);
        if (hosting && all.size() == 1) ui.wrapped(area.left(), top + ROW * 2, area.width(), 3,
            Component.translatable("lobby.veiled.book.nobody"), BookUi.FADE);
        ui.arrows("players", area, page, pages, next -> {
            people.forgetGone();
            page = next;
        });
    }

    private void showRequest() {
        var all = people.all();
        for (int i = 0; i < all.size(); i++) if (all.get(i).request != null) {
            page = i / rows;
            return;
        }
    }

    private void row(BookUi ui, UiRect area, int y, RoomPeople.Person person, RoomView room, HostAccessModel access) {
        ui.face(person.id, area.left(), y, FACE, person.gone);
        int right = area.right();
        if (person.request != null) {
            var request = person.request;
            right = ui.linkRight("deny/" + person.id, right, y + 1, Component.translatable("lobby.veiled.book.deny"), BookUi.FADE,
                () -> access.decide(request, false)) - 9;
            var summary = access.summary();
            if (summary != null && summary.locked()) {
                var closed = Component.translatable("lobby.veiled.book.door_closed");
                ui.right(right, y + 1, closed, BookUi.FADE);
                right -= ui.font().width(closed) + 4;
            } else right = ui.linkRight("allow/" + person.id, right, y + 1, Component.translatable("lobby.veiled.book.let_in"), BookUi.GREEN, () -> {
                if (!access.canDecide(request, true)) return;
                person.letIn();
                access.decide(request, true);
            }) - 4;
        } else {
            var status = status(person, room);
            var text = Component.translatable("lobby.veiled.person." + status);
            int left = right - ui.font().width(text);
            var toggle = room.capabilities().editSetup() && !person.justLetIn() ? nextState(person) : null;
            int color = status.equals("ready") ? BookUi.GREEN : BookUi.FADE;
            if (toggle == null) ui.text(left, y + 1, text, color);
            else ui.hit("take_part/" + person.id, new UiRect(left, y, right, y + ROW - 2), text, true,
                Component.translatable("lobby.veiled.book.take_part." + toggle.name().toLowerCase(java.util.Locale.ROOT), person.name),
                () -> ClientPlayNetworking.send(new SetLobbyParticipantStatePayload(room.roomEpoch(), UUID.randomUUID(),
                    ClientRoomState.view().preferenceRevision(), person.id, toggle)), (graphics, hovered) -> {
                    graphics.text(ui.font(), text, left, y + 1, hovered ? BookUi.INK : color, false);
                    if (hovered) graphics.fill(left, y + 10, left + ui.font().width(text) - 1, y + 11, BookUi.INK);
                });
            right = left - 4;
        }

        var player = Minecraft.getInstance().player;
        boolean own = player != null && player.getUUID().equals(person.id);
        int x = area.left() + FACE + 5;
        if (person.request != null && person.unverified) {
            var mark = Component.translatable("lobby.veiled.book.unverified");
            if (ui.font().width(person.name) + ui.font().width(mark) + 5 > right - x) mark = Component.literal("?");
            right -= ui.font().width(mark);
            ui.text(right, y + 1, mark, BookUi.AMBER);
            ui.hint(new UiRect(x, y, right + ui.font().width(mark), y + ROW - 2), Component.literal(person.name).append("\n")
                .append(Component.translatable("lobby.veiled.book.unverified.help")));
            right -= 5;
        }
        ui.text(x, y + 1, right - x, own ? BookUi.bold(Component.translatable("lobby.veiled.book.you")) : Component.literal(person.name),
            person.gone ? BookUi.FADE : BookUi.INK);
    }

    private static JoinState nextState(RoomPeople.Person person) {
        if (person.gone) return person.player == null ? null : JoinState.EXPLICIT_YES;
        if (person.player == null) return null;
        if (person.player.included()) return JoinState.EXPLICIT_NO;
        return person.player.online() ? JoinState.UNDECIDED : JoinState.EXPLICIT_YES;
    }

    private static String status(RoomPeople.Person person, RoomView room) {
        if (person.gone) return "left";
        if (person.joining()) return "joining";
        var player = person.player;
        if (room.privateRoom().filter(view -> view.owner().equals(person.id)).isPresent() && player.included()) return "host";
        if (!player.online() && player.included()) return "offline";
        return switch (player.presence()) {
            case MATCH_PARTICIPANT -> "playing";
            case MATCH_OBSERVER -> "watching";
            default -> !player.included() ? "sits_out"
                : room.stage() == RoomStage.PREPARING ? "starting"
                : player.readiness() == ReadyState.READY ? "ready"
                : player.readiness() == ReadyState.NOT_READY ? "not_ready" : "joining";
        };
    }
}
