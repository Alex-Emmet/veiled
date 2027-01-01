package net.methanium.veiled.client.screen.setup.room;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.network.view.setup.room.RoomStage;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

final class RoomStartPage implements RoomBookPage {
    private final PrivateRoomScreen screen;
    private int page;

    RoomStartPage(PrivateRoomScreen screen) { this.screen = screen; }

    @Override public void build(BookUi ui, UiRect area) {
        // The start uses exactly this view, so the server rejects it if anything changed since it was shown.
        var reviewed = ClientRoomState.view();
        var entries = screen.checklist();
        int footer = BookLayout.footer(area), listBottom = footer - 58;
        var pages = pages(ui, area, entries, listBottom - (area.top() + 18));
        page = Math.min(page, pages.size() - 1);
        int right = area.right();
        if (pages.size() > 1) right = ui.linkRight("more", right, area.top(), Component.translatable("lobby.veiled.start.more", page + 1, pages.size()),
            BookUi.RED, () -> page = (page + 1) % pages.size()) - 6;
        ui.text(area.left(), area.top(), right - area.left(), ui.label("lobby.veiled.start.title", right - area.left(), true), BookUi.INK);
        ui.rule(area, area.top() + 12);
        int y = area.top() + 18;
        for (var entry : pages.get(page)) y += entry(ui, area, y, entries.indexOf(entry), entry);

        var model = SetupDashboardModel.get();
        boolean waiting = reviewed.stage() == RoomStage.WAITING;
        boolean problem = entries.stream().anyMatch(entry -> entry.kind() == RoomChecklist.Kind.PROBLEM);
        boolean warning = entries.stream().anyMatch(entry -> entry.kind() == RoomChecklist.Kind.WARNING);
        boolean settled = ClientSetupSnapshotState.revisionsCurrent() && !model.dirty() && !model.busy();
        var blocked = model.startBlock(ClientSetupSnapshotState.available());
        boolean ready = waiting && !problem && settled && blocked == null && reviewed.capabilities().startMatch();
        Component message = !waiting ? Component.translatable("lobby.veiled.stage." + reviewed.stage().name().toLowerCase(java.util.Locale.ROOT))
            : model.startPending() ? Component.translatable("lobby.veiled.start.asking")
            : problem ? Component.translatable("lobby.veiled.start.fix_first")
            : model.error() != null ? model.error()
            : !settled ? Component.translatable("lobby.veiled.start.saving")
            : blocked != null ? blocked
            : warning ? Component.translatable("lobby.veiled.start.anyway_hint") : null;
        if (message != null) {
            boolean bad = waiting && !model.startPending() && (problem || model.error() != null || settled && blocked != null);
            ui.center(area, footer - 54, message, bad ? BookUi.RED : warning && ready ? BookUi.AMBER : BookUi.FADE);
            if (ui.font().width(message) > area.width()) ui.hint(new UiRect(area.left(), footer - 55, area.right(), footer - 44), message);
        }
        ui.button("start", new UiRect(area.left(), footer - 42, area.right(), footer - 22), Component.translatable(model.startPending()
            ? "screen.veiled.setup.retry_start" : warning && ready ? "lobby.veiled.start.anyway" : "screen.veiled.match_setup.start"),
            ready || model.startPending(), null, () -> model.start(reviewed));
        screen.stopLink(ui, area);
        if (problem) net.methanium.veiled.client.onboarding.OnboardingExposure.roomTopic(screen, "room.start_blocker", reviewed.startStatus().issues());
    }

    private static List<List<RoomChecklist.Entry>> pages(BookUi ui, UiRect area, List<RoomChecklist.Entry> entries, int height) {
        var pages = new ArrayList<List<RoomChecklist.Entry>>();
        var current = new ArrayList<RoomChecklist.Entry>();
        int used = 0;
        for (var entry : entries) {
            int next = height(ui, area, entry);
            if (!current.isEmpty() && used + next > height + 6) {
                pages.add(List.copyOf(current));
                current.clear();
                used = 0;
            }
            current.add(entry);
            used += next;
        }
        pages.add(current);
        return pages;
    }
    private static int lines(BookUi ui, UiRect area, RoomChecklist.Entry entry) { return Math.min(4, ui.font().split(entry.text(), area.width() - 14).size()); }
    private static int height(BookUi ui, UiRect area, RoomChecklist.Entry entry) {
        return lines(ui, area, entry) * 10 + (entry.note() == null && entry.link() == null ? 0 : stacked(ui, area, entry) ? 20 : 10) + 6;
    }
    private static boolean stacked(BookUi ui, UiRect area, RoomChecklist.Entry entry) {
        return entry.note() != null && entry.link() != null && ui.font().width(entry.note()) + ui.font().width(entry.link()) + 6 > area.width() - 14;
    }

    private static int entry(BookUi ui, UiRect area, int y, int index, RoomChecklist.Entry entry) {
        ui.paint((graphics, hovered) -> mark(ui, graphics, area.left(), y, entry.kind()));
        int x = area.left() + 14, noteY = y + 1 + lines(ui, area, entry) * 10;
        ui.wrapped(x, y + 1, area.width() - 14, 4, entry.text(), BookUi.INK);
        int right = area.right();
        boolean stacked = stacked(ui, area, entry);
        if (entry.link() != null) right = ui.linkRight("problem/" + index, right, stacked ? noteY + 10 : noteY, entry.link(), BookUi.RED, entry.open()) - 6;
        if (entry.note() != null) ui.text(x, noteY, (stacked ? area.right() : right) - x, entry.note(), BookUi.FADE);
        return height(ui, area, entry);
    }

    private static void mark(BookUi ui, GuiGraphicsExtractor graphics, int x, int y, RoomChecklist.Kind kind) {
        graphics.fill(x, y, x + 9, y + 9, switch (kind) {
            case FINE -> 0xFF4C8A3A;
            case WARNING -> 0xFFD08A20;
            case PROBLEM -> BookUi.RED;
        });
        if (kind != RoomChecklist.Kind.FINE) {
            graphics.text(ui.font(), "!", x + 4, y + 1, BookUi.WHITE, false);
            return;
        }
        int[] rows = {4, 5, 6, 5, 4, 3, 2};
        for (int i = 0; i < rows.length; i++) graphics.fill(x + 1 + i, y + rows[i], x + 2 + i, y + rows[i] + 2, BookUi.WHITE);
    }
}
