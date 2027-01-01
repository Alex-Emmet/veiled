package net.methanium.veiled.client.hosting;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.methanium.veiled.client.presentation.TechnicalIdentifierText;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.room.BookLayout;
import net.methanium.veiled.client.screen.setup.room.BookUi;
import net.methanium.veiled.client.screen.setup.room.RoomBookPage;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.archive.PackageWorkPhase;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The host's map choice, before the first launch and inside a running lobby. */
public final class HostMapPage implements RoomBookPage {
    /** A fraction below zero hides the bar. */
    public record Status(Component text, double fraction, boolean failed, Component link, Runnable action) {}
    public interface Target {
        void choose(MapRelease release, boolean clearRules);
        Status status();
        boolean room();
    }
    private enum View { GRID, DETAILS, VERSIONS, TECHNICAL }
    private static final int IDENTIFIER_BUDGET = 17;

    private final Screen screen;
    private final Target target;
    private final MapCatalogueFetchController fetch;
    private final MapReleaseActions actions;
    private final Runnable listener = this::catalogueChanged;
    private List<MapRelease> releases = List.of();
    private View view = View.GRID;
    private MapRelease shown;
    private MapVersions versions;
    private MapRelease wanted;
    private boolean clearRules, clearWanted, lastPage;
    private long catalogueRevision;
    private int page, subPage, versionsRevision;

    public HostMapPage(Screen screen, Target target) {
        this.screen = screen;
        this.target = target;
        actions = new MapReleaseActions(screen);
        fetch = target.room() ? ClientCatalogueWorkflows.acquireRoom() : new MapCatalogueFetchController();
        fetch.start(target.room(), listener);
        catalogueChanged();
    }
    public static HostMapPage room(Screen screen) { return new HostMapPage(screen, new RoomTarget()); }

    private void catalogueChanged() {
        if (catalogueRevision != fetch.pageRevision()) {
            catalogueRevision = fetch.pageRevision();
            page = lastPage ? Integer.MAX_VALUE : 0;
        }
        lastPage = false;
        if (target.room() && fetch.selectedId() == null) {
            var submitted = ClientHostedMapSelection.get().intent();
            var host = PrivateHosting.host();
            var committed = host == null ? null : host.committedAdvertisement();
            if (submitted != null) fetch.select(submitted.releaseId(), submitted.selection(), false);
            else if (committed != null) fetch.select(committed.releaseId(), committed.selection(), false);
        }
        releases = fetch.model().rows();
    }

    @Override public void build(BookUi ui, UiRect area) {
        if (wanted != null && !SetupDashboardModel.get().saving() && !SetupDashboardModel.get().busy() && ClientSetupSnapshotState.revisionsCurrent()) {
            var release = wanted;
            wanted = null;
            target.choose(release, clearWanted);
        }
        switch (view) {
            case GRID -> grid(ui, area);
            case DETAILS -> details(ui, area);
            case VERSIONS -> versions(ui, area);
            case TECHNICAL -> technical(ui, area);
        }
    }

    @Override public String arrows() { return view == View.GRID ? "maps" : "versions"; }
    @Override public boolean back() {
        if (view == View.GRID) return false;
        open(view == View.DETAILS ? View.GRID : View.DETAILS, shown);
        return true;
    }
    private void open(View next, MapRelease release) {
        view = next;
        shown = next == View.GRID ? null : release;
        subPage = 0;
        if (next != View.VERSIONS && versions != null) {
            versions.close();
            versions = null;
        }
        if (next == View.GRID) actions.close();
    }

    private void choose(MapRelease release, boolean clear) {
        if (!target.room()) {
            target.choose(release, clear);
            return;
        }
        // Wait for the last edit to be saved, so the new map keeps it.
        wanted = release;
        clearWanted = clear;
    }

    private boolean current(MapRelease release) {
        var host = PrivateHosting.host();
        var committed = !target.room() || host == null ? null : host.committedAdvertisement();
        return committed != null && release.releaseId().equals(committed.releaseId()) && release.selection().equals(committed.selection());
    }
    private boolean chosen(MapRelease release) {
        if (wanted != null) return wanted.equals(release);
        var intended = target.room() ? ClientHostedMapSelection.get().intendedSelection() : null;
        if (intended != null && ClientHostedMapSelection.get().busy()) return release.selection().equals(intended);
        return target.room() ? current(release) : PrivateHosting.host() != null && PrivateHosting.busy() && release.equals(PrivateHosting.host().release());
    }
    private static List<MapCompatibility.Mismatch> mismatches(MapRelease release) {
        return release.compatibility().mismatches(HostCompatibility.current(release.compatibility().requiredStemIds()));
    }
    private static boolean compatible(MapRelease release) {
        return release.compatibility().canLoadOn(HostCompatibility.current(release.compatibility().requiredStemIds()));
    }
    private MapCatalogueFetchController.Installation installation(MapRelease release) {
        return fetch.installed().getOrDefault(release.selection().archiveSha256(), MapCatalogueFetchController.Installation.REMOTE);
    }

    private void grid(BookUi ui, UiRect area) {
        var title = BookUi.bold(Component.translatable("screen.veiled.dashboard.map"));
        ui.text(area.left(), area.top(), title, BookUi.INK);
        int titleWidth = ui.font().width(title) + 6;
        ui.text(area.left() + titleWidth, area.top(), area.width() - titleWidth, Component.translatable("lobby.veiled.map.choose_one"), BookUi.FADE);

        int gap = 4, columns = Math.max(2, (area.width() + gap) / 112), cardWidth = (area.width() - gap * (columns - 1)) / columns;
        int pictureHeight = cardWidth * 38 / 80, cardHeight = pictureHeight + 24;
        int top = area.top() + 14, bottom = BookLayout.footer(area) - 42;
        int rows = Math.max(1, (bottom - top + 4) / (cardHeight + 4)), perPage = rows * columns;
        int pages = Math.max(1, (releases.size() + perPage - 1) / perPage);
        page = Math.min(page, pages - 1);
        for (int i = page * perPage; i < Math.min(releases.size(), (page + 1) * perPage); i++) {
            int slot = i - page * perPage;
            int left = area.left() + slot % columns * (cardWidth + gap), cardTop = top + slot / columns * (cardHeight + 4);
            card(ui, new UiRect(left, cardTop, left + cardWidth, cardTop + cardHeight), pictureHeight, releases.get(i));
        }
        if (releases.isEmpty()) ui.wrapped(area.left(), top + 4, area.width(), 5, Component.translatable(
            fetch.warning().equals("hosting.veiled.choose_map") ? "lobby.veiled.map.none" : fetch.warning()), BookUi.FADE);

        progress(ui, area);
        boolean previous = page > 0 || fetch.hasPreviousPage(), next = page + 1 < pages || fetch.hasNextPage();
        boolean catalogued = fetch.hasPreviousPage() || fetch.hasNextPage();
        ui.arrows("maps", area, catalogued ? Component.translatable("lobby.veiled.map.more") : Component.translatable("lobby.veiled.book.page", page + 1, pages),
            previous ? () -> turn(false, pages) : null, next ? () -> turn(true, pages) : null);
    }

    private void turn(boolean forward, int pages) {
        if (forward ? page + 1 < pages : page > 0) page += forward ? 1 : -1;
        else {
            lastPage = !forward;
            fetch.turnPage(forward);
        }
    }

    private void card(BookUi ui, UiRect card, int pictureHeight, MapRelease release) {
        boolean compatible = compatible(release), trial = compatible && !mismatches(release).isEmpty(), marked = chosen(release);
        var installation = installation(release);
        boolean damaged = installation == MapCatalogueFetchController.Installation.INSTALLED_DAMAGED;
        Component note = current(release) ? Component.translatable("lobby.veiled.map.in_use")
            : !compatible ? Component.translatable("lobby.veiled.map.incompatible")
            : damaged ? Component.translatable("lobby.veiled.map.damaged")
            : Component.translatable("lobby.veiled.map.players", release.capacity());
        int color = current(release) ? BookUi.GREEN : !compatible || damaged ? BookUi.RED : BookUi.FADE;
        var picture = new UiRect(card.left(), card.top(), card.right(), card.top() + pictureHeight);
        var image = MapPictures.of(release);
        String name = ui.fit(Component.literal(release.displayName()), card.width() - 2), shownNote = ui.fit(note, card.width() - 2);
        var help = Component.literal(release.displayName()).append("\n").append(note);
        if (!release.description().isBlank()) help.append("\n").append(release.description());

        ui.hit("map/" + release.releaseId(), card, Component.literal(release.displayName()).append(". ").append(note), true, help, () -> {
            if (!compatible || trial) open(View.DETAILS, release);
            else if (!current(release) || damaged) choose(release, false);
        }, (graphics, hovered) -> {
            if (marked || hovered) {
                graphics.fill(card.left() - 2, card.top() - 2, card.right() + 2, card.bottom() + 1, marked ? BookUi.RED : BookUi.RULE);
                graphics.fill(card.left() - 1, card.top() - 1, card.right() + 1, card.bottom(), 0xFFFBF1DC);
            }
            picture(ui, graphics, picture, image, release.displayName());
            graphics.text(ui.font(), name, card.left() + 1, picture.bottom() + 3, BookUi.INK, false);
            graphics.text(ui.font(), shownNote, card.left() + 1, picture.bottom() + 13, color, false);
        });
        var info = new UiRect(card.right() - 13, card.top() + 1, card.right() - 1, card.top() + 13);
        ui.hit("map_details/" + release.releaseId(), info, Component.translatable("lobby.veiled.map.details", release.displayName()), true,
            Component.translatable("lobby.veiled.map.details", release.displayName()), () -> open(View.DETAILS, release), (graphics, hovered) -> {
                graphics.fill(info.left(), info.top(), info.right(), info.bottom(), hovered ? 0xE03B2A1E : 0x903B2A1E);
                graphics.text(ui.font(), "i", info.left() + 5, info.top() + 2, 0xFFFFFFFF, false);
            });
    }

    /** Draws the picture, or the map's name on plain parchment when it has none. */
    public static void picture(BookUi ui, net.minecraft.client.gui.GuiGraphicsExtractor graphics, UiRect area,
            net.minecraft.resources.Identifier image, String name) {
        if (image != null) {
            MapPictures.draw(graphics, image, area);
            return;
        }
        graphics.fill(area.left(), area.top(), area.right(), area.bottom(), 0xFFB89E72);
        graphics.fill(area.left() + 1, area.top() + 1, area.right() - 1, area.bottom() - 1, 0xFFE2CDA4);
        for (int i = 1; i < 4; i++) {
            int x = area.left() + area.width() * i / 4;
            graphics.fill(x, area.top() + 1, x + 1, area.bottom() - 1, 0x30705030);
        }
        graphics.fill(area.left() + 1, area.top() + area.height() / 2, area.right() - 1, area.top() + area.height() / 2 + 1, 0x30705030);
        String initial = name.isBlank() ? "?" : name.substring(0, name.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT);
        int scale = area.height() >= 50 ? 3 : 2;
        graphics.pose().pushMatrix();
        graphics.pose().translate(area.left() + (area.width() - ui.font().width(initial) * scale) / 2f, area.top() + (area.height() - 7 * scale) / 2f);
        graphics.pose().scale(scale, scale);
        graphics.text(ui.font(), initial, 0, 0, 0xFF8A6B44, false);
        graphics.pose().popMatrix();
    }

    /** The space below the maps is always kept free for this line. */
    private void progress(BookUi ui, UiRect area) {
        int y = BookLayout.footer(area) - 38;
        var status = wanted != null ? new Status(Component.translatable("lobby.veiled.map.changing", wanted.displayName()), 0, false,
            Component.translatable("gui.cancel"), () -> wanted = null) : target.status();
        if (status == null) return;
        int right = area.right();
        if (status.action() != null) right = ui.linkRight("map_status", right, y, status.link(), BookUi.RED, status.action()) - 6;
        ui.wrapped(area.left(), y, right - area.left(), status.fraction() < 0 ? 3 : 1, status.text(), status.failed() ? BookUi.RED : BookUi.INK);
        if (status.fraction() >= 0) ui.progress(area, y + 13, status.fraction());
    }

    private void details(BookUi ui, UiRect area) {
        var release = shown;
        var mismatches = mismatches(release);
        boolean compatible = compatible(release), trial = compatible && !mismatches.isEmpty();
        var installation = installation(release);
        boolean cached = installation == MapCatalogueFetchController.Installation.INSTALLED_VALID;
        ui.text(area.left(), area.top(), area.width(), BookUi.bold(Component.literal(release.displayName())), BookUi.INK);

        int y = area.top() + 13, pictureHeight = Math.min(area.width() * 9 / 16, Math.max(24, area.height() - 142));
        var picture = new UiRect(area.left(), y, area.right(), y + pictureHeight);
        var image = MapPictures.of(release);
        ui.paint((graphics, hovered) -> picture(ui, graphics, picture, image, release.displayName()));
        y += pictureHeight + 4;
        ui.text(area.left(), y, area.width(), Component.translatable("lobby.veiled.map.facts", release.capacity(),
            fetch.model().label(release), size(release.archiveBytes())), BookUi.FADE);
        y += 11;
        String problem = actions.status() != null ? actions.status() : null;
        Component line = problem != null ? Component.translatable(problem)
            : !compatible ? Component.translatable("hosting.veiled.compatibility_mismatch", Component.translatable("hosting.veiled.compatibility." + mismatches.getFirst().category()))
            : trial ? Component.translatable("hosting.veiled.compatibility_trial")
            : release.description().isBlank() ? Component.translatable("hosting.veiled.installation." + installation.name().toLowerCase(Locale.ROOT))
            : Component.literal(release.description());
        ui.wrapped(area.left(), y, area.width(), 3, line, problem == null && !compatible ? BookUi.RED : BookUi.INK);
        y += 33;

        ui.button("use_map", new UiRect(area.left(), y, area.right(), y + 20), Component.translatable(current(release) ? "lobby.veiled.map.in_use"
            : trial ? cached ? "hosting.veiled.try_version" : "hosting.veiled.download_and_try"
            : cached ? "lobby.veiled.map.use" : "lobby.veiled.map.download_and_use"), compatible && !current(release) && !actions.busy(), null, () -> {
                choose(release, clearRules);
                open(View.GRID, null);
            });
        y += 23;
        ui.tick("keep_rules", new UiRect(area.left(), y - 1, area.right(), y + 10), Component.translatable("lobby.veiled.map.keep_rules"),
            !clearRules, true, Component.translatable("lobby.veiled.map.keep_rules.description"), () -> clearRules = !clearRules);
        y += 14;

        int half = area.left() + area.width() / 2 + 2;
        if (release.preview() != null && !actions.busy()) ui.link("preview", area.left(), y, Component.translatable("lobby.veiled.map.look"), BookUi.RED,
            () -> actions.preview(release));
        if (release.panorama() != null) ui.link("panorama", half, y, Component.translatable("lobby.veiled.map.look_around"), BookUi.RED, () ->
            Minecraft.getInstance().gui.setScreen(RoomNavigation.child(screen, new net.methanium.veiled.client.panorama.PanoramaPreviewScreen(
                screen, release.panorama().reference(), false, release))));
        y += 13;
        var family = fetch.model().family(release);
        if (family != null) ui.link("versions", area.left(), y, Component.translatable("hosting.veiled.versions"), BookUi.RED, () -> {
            versions = new MapVersions(family);
            versionsRevision = 0;
            open(View.VERSIONS, release);
        });
        if (installation != MapCatalogueFetchController.Installation.REMOTE && compatible && !actions.busy()
                && PrivateHosting.configuration().catalogueBaseUri() != null && (target.room() || !PrivateHosting.busy()))
            ui.link("repair", half, y, Component.translatable("lobby.veiled.map.check_files"), BookUi.RED, () -> {
                if (!target.room()) actions.repair(release, fetch::refreshLocal);
                else {
                    choose(release, false);
                    open(View.GRID, null);
                }
            });

        backLink(ui, area);
        ui.linkRight("technical", area.right(), area.bottom() - 10, Component.translatable("lobby.veiled.map.technical"), BookUi.FADE,
            () -> open(View.TECHNICAL, release));
    }

    private void backLink(BookUi ui, UiRect area) {
        ui.link("back", area.left(), area.bottom() - 10, Component.translatable("gui.veiled.back"), BookUi.FADE, this::back);
    }

    private static Component size(long bytes) {
        return Component.translatable("lobby.veiled.map.megabytes", String.format(Locale.ROOT, bytes < 10_485_760 ? "%.1f" : "%.0f", bytes / 1_048_576.0));
    }

    private void versions(BookUi ui, UiRect area) {
        ui.text(area.left(), area.top(), area.width(), BookUi.bold(Component.translatable("lobby.veiled.map.versions", shown.displayName())), BookUi.INK);
        ui.rule(area, area.top() + 12);
        if (versionsRevision != versions.revision()) {
            versionsRevision = versions.revision();
            subPage = 0;
        }
        var rows = versions.versions();
        int top = area.top() + 18, perPage = Math.max(1, (BookLayout.footer(area) - 16 - top) / 14), pages = Math.max(1, (rows.size() + perPage - 1) / perPage);
        for (int i = subPage * perPage; i < Math.min(rows.size(), (subPage + 1) * perPage); i++) {
            var version = rows.get(i);
            int y = top + (i - subPage * perPage) * 14;
            var size = size(version.release().archiveBytes());
            int sizeLeft = area.right() - ui.font().width(size);
            ui.right(area.right(), y, size, BookUi.FADE);
            ui.link("version/" + version.release().releaseId(), area.left(), y,
                Component.literal(ui.fit(Component.literal(version.versionLabel()), sizeLeft - area.left() - 6)),
                version.release().equals(shown) ? BookUi.GREEN : BookUi.INK, () -> {
                    fetch.model().choose(versions.family(), version);
                    fetch.select(version.release().releaseId(), version.release().selection(), true);
                    releases = fetch.model().rows();
                    open(View.DETAILS, version.release());
                });
        }
        if (versions.status() != null) ui.wrapped(area.left(), top + (rows.isEmpty() ? 0 : perPage * 14), area.width(), 2,
            Component.translatable(versions.status()), BookUi.FADE);

        boolean previous = subPage > 0 || versions.hasPrevious(), next = subPage + 1 < pages || versions.hasNext();
        if (previous || next) ui.arrows("versions", area, Component.translatable("lobby.veiled.book.page", subPage + 1, pages),
            !previous ? null : () -> { if (subPage > 0) subPage--; else versions.turn(false); },
            !next ? null : () -> { if (subPage + 1 < pages) subPage++; else versions.turn(true); });
        else backLink(ui, area);
    }

    private record Identifier(Component label, TechnicalIdentifierText.Value value) {}

    private void technical(BookUi ui, UiRect area) {
        ui.text(area.left(), area.top(), area.width(), BookUi.bold(Component.translatable("lobby.veiled.map.technical")), BookUi.INK);
        ui.rule(area, area.top() + 12);
        var rows = new ArrayList<Identifier>();
        rows.add(new Identifier(Component.translatable("hosting.veiled.archive_sha256"),
            TechnicalIdentifierText.compact(shown.selection().archiveSha256(), IDENTIFIER_BUDGET)));
        rows.add(new Identifier(Component.translatable("lobby.veiled.map.revisions"), new TechnicalIdentifierText.Value(
            shown.selection().metadataRevision() + " / " + shown.selection().artifactRevision(),
            shown.selection().metadataRevision() + " / " + shown.selection().artifactRevision())));
        for (var mismatch : mismatches(shown)) for (boolean required : new boolean[] {true, false})
            rows.add(new Identifier(Component.translatable(required ? "hosting.veiled.identifier_required" : "hosting.veiled.identifier_installed",
                Component.translatable("hosting.veiled.compatibility." + mismatch.category())),
                mismatchValue(mismatch, required ? mismatch.required() : mismatch.installed())));

        int top = area.top() + 18, perPage = Math.max(1, (BookLayout.footer(area) - 4 - top) / 24), pages = (rows.size() + perPage - 1) / perPage;
        subPage = Math.min(subPage, pages - 1);
        for (int i = subPage * perPage; i < Math.min(rows.size(), (subPage + 1) * perPage); i++) {
            var row = rows.get(i);
            int y = top + (i - subPage * perPage) * 24;
            ui.text(area.left(), y, area.width(), row.label(), BookUi.INK);
            int right = ui.linkRight("copy/" + i, area.right(), y + 10, Component.translatable("lobby.veiled.map.copy"), BookUi.RED,
                () -> Minecraft.getInstance().keyboardHandler.setClipboard(row.value().full()));
            ui.text(area.left(), y + 10, right - area.left() - 6, Component.literal(row.value().compact()), BookUi.FADE);
        }
        if (pages > 1) ui.arrows("versions", area, subPage, pages, next -> subPage = next);
        else backLink(ui, area);
    }

    static TechnicalIdentifierText.Value mismatchValue(MapCompatibility.Mismatch mismatch, String full) {
        return switch (mismatch.category()) {
            case "content" -> TechnicalIdentifierText.contentDigest(full, IDENTIFIER_BUDGET);
            case "build", "legacy_mods" -> TechnicalIdentifierText.compact(full, IDENTIFIER_BUDGET);
            default -> new TechnicalIdentifierText.Value(full, full);
        };
    }

    @Override public void close() {
        actions.close();
        if (versions != null) versions.close();
        fetch.detach(listener);
        if (!target.room()) fetch.close();
    }

    private static final class RoomTarget implements Target {
        private MapRelease last;
        private boolean lastClear;

        @Override public boolean room() { return true; }
        @Override public void choose(MapRelease release, boolean clearRules) {
            last = release;
            lastClear = clearRules;
            ClientHostedMapSelection.get().submit(release, clearRules);
        }
        @Override public Status status() {
            var running = ClientHostedMapProgress.status();
            if (running != null) return running;
            var selection = ClientHostedMapSelection.get();
            if (selection.busy()) return new Status(Component.translatable("lobby.veiled.map.changing", last == null ? "" : last.displayName()), 0, false, null, null);

            var result = selection.result();
            String error = result != null && !result.errorKey().isEmpty() ? result.errorKey() : selection.diagnostic();
            if (!error.isEmpty() && !error.equals("error.veiled.setup.selection_cancelled"))
                return new Status(Component.translatable(error), -1, true, last == null ? null : Component.translatable("lobby.veiled.code.retry"),
                    last == null ? null : () -> choose(last, lastClear));
            return ClientRoomState.view().privateRoom().filter(room -> !room.mapName().isEmpty()).map(room -> new Status(
                Component.translatable("lobby.veiled.map.holds", room.mapName(), room.mapCapacity()), -1, false, null, null)).orElse(null);
        }
    }

    static Status progress(PackageWorkPhase phase, String name, long received, long expected, Runnable cancel) {
        boolean downloading = phase == PackageWorkPhase.DOWNLOADING && expected > 0;
        double fraction = downloading ? (double) received / expected : phase == PackageWorkPhase.QUEUED || phase == PackageWorkPhase.AUTHENTICATING ? 0 : 1;
        var text = name.isEmpty() ? Component.translatable("lobby.veiled.start.map_changing")
            : downloading ? Component.translatable("lobby.veiled.map.getting", name, Math.clamp((int) (fraction * 100), 0, 100))
            : Component.translatable(phase == PackageWorkPhase.COMMITTING ? "lobby.veiled.map.saving" : "lobby.veiled.map.checking", name);
        return new Status(text, fraction, false, cancel == null ? null : Component.translatable("gui.cancel"), cancel);
    }
}
