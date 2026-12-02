package net.methanium.veiled.client.hosting;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;
import net.methanium.veiled.client.screen.setup.room.RoomPage;
import net.methanium.veiled.client.screen.setup.room.RoomPageHost;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.archive.CartographyPreviewPages;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;
import net.methanium.veiled.network.view.setup.room.RoomStage;
import net.methanium.veiled.network.view.setup.room.WaitingMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

public final class HostCataloguePage implements RoomPage {
    private final MapCatalogueFetchController fetch;
    private final MapCatalogueModel model;
    private final java.util.function.Consumer<MapRelease> launchChoice;
    public HostCataloguePage() { this(null); }
    public HostCataloguePage(java.util.function.Consumer<MapRelease> launchChoice) {
        this.launchChoice = launchChoice;
        fetch = launchChoice == null ? ClientCatalogueWorkflows.acquireRoom() : new MapCatalogueFetchController();
        model = fetch.model();
    }
    private final List<AbstractWidget> widgets = new ArrayList<>();
    private final Map<AbstractWidget, Integer> widgetTops = new java.util.IdentityHashMap<>();
    private final net.methanium.veiled.client.screen.widgets.VerticalScrollState scroll =
        new net.methanium.veiled.client.screen.widgets.VerticalScrollState();
    private int contentHeight;
    private final Runnable catalogueListener = this::catalogueChanged;
    private RoomPageHost host;
    private List<MapRelease> releases = List.of();
    private Map<String, MapCatalogueFetchController.Installation> installed = Map.of();
    private int page;
    private long cataloguePageRevision;
    private boolean clearOverrides, busy, compactActions, showLastCataloguePage;
    private long generation;
    private String status = "hosting.veiled.loading_maps";
    private net.methanium.veiled.hosting.transport.OwnedResources contentWork;
    private Button select, preview, panorama, cancel;
    private java.util.concurrent.atomic.AtomicBoolean contentCancelled;
    private Component blocker;

    @Override public void mount(RoomPageHost host) {
        this.host = host;
        fetch.start(launchChoice == null, catalogueListener);
        catalogueChanged();
    }

    private <T extends AbstractWidget> T add(T widget) {
        widgets.add(widget);
        widgetTops.put(widget, widget.getY() - host.body().top());
        host.add().accept(widget);
        return widget;
    }

    private void rebuild() {
        if (host == null) return;
        widgets.forEach(host.remove());
        widgets.clear();
        widgetTops.clear();
        int x = host.body().left(), w = host.body().width(), top = host.body().top();
        int rows = Math.max(1, (host.body().height() - 82) / 24);
        boolean compact = host.body().height() < 106;
        if (compact) {
            rebuildCompact(x, w, top);
            positionWidgets();
            update();
            return;
        }
        page = Math.min(page, Math.max(0, (releases.size() - 1) / rows));
        int first = page * rows;
        for (int i = first; i < Math.min(releases.size(), first + rows); i++) {
            var release = releases.get(i);
            var label = Component.literal((release.equals(selected()) ? "> " : "") + release.displayName() + " · "
                + model.label(release) + " / " + release.capacity() + " / ")
                .append(Component.translatable("hosting.veiled.installation." + installation(release).name().toLowerCase(java.util.Locale.ROOT)));
            var button = add(Button.builder(label, b -> {
                selectRow(release);
            }).bounds(x, top + (i - first) * 24, w, 20).build());
            button.setTooltip(Tooltip.create(Component.literal(release.description()).append("\n")
                .append(Component.translatable("hosting.veiled.release_revisions", release.selection().metadataRevision(), release.selection().artifactRevision()))
                .append("\n").append(Component.translatable("hosting.veiled.download_size", release.archiveBytes() / 1024))));
        }
        int y = top + rows * 24;
        add(Button.builder(Component.literal("<"), b -> movePage(false, rows)).bounds(x, y, 30, 20).build())
            .active = page > 0 || fetch.hasPreviousPage();
        add(Button.builder(Component.literal(">"), b -> movePage(true, rows)).bounds(x + w - 30, y, 30, 20).build())
            .active = first + rows < releases.size() || fetch.hasNextPage();
        int half = Math.max(1, (w - 76) / 2);
        preview = add(Button.builder(Component.translatable("hosting.veiled.preview"), b -> preview()).bounds(x + 34, y, half, 20).build());
        panorama = add(Button.builder(Component.translatable("panorama.veiled.preview"), b -> {
            var release = selected();
            if (release != null && release.panorama() != null) Minecraft.getInstance().gui.setScreen(RoomNavigation.child(host.screen(),
                new net.methanium.veiled.client.panorama.PanoramaPreviewScreen(host.screen(), release.panorama().reference(), false, release)));
        }).bounds(x + 38 + half, y, half, 20).build());
        y += 24;
        int halfAction = Math.max(1, (w - 4) / 2);
        add(Button.builder(Component.translatable(clearOverrides ? "hosting.veiled.clear_overrides" : "hosting.veiled.preserve_overrides"), b -> {
            clearOverrides = !clearOverrides; rebuild();
        }).bounds(x, y, halfAction, 20).build()).active = !busy;
        select = add(Button.builder(Component.translatable("hosting.veiled.select_installed"), b -> select()).bounds(x + halfAction + 4, y, halfAction, 20).build());
        y += 24;
        int third = Math.max(1, (w - 8) / 3);
        cancel = add(Button.builder(Component.translatable(launchChoice == null ? "hosting.veiled.cancel_selection" : "hosting.veiled.repair"), b -> {
            if (launchChoice == null) ClientHostedMapProgress.cancel(); else repair();
        }).bounds(x, y, third, 20).build());
        add(Button.builder(Component.translatable("hosting.veiled.versions"), b -> versions()).bounds(x + third + 4, y, third, 20).build()).active = selected() != null && model.family(selected()) != null && !busy;
        add(Button.builder(Component.translatable("hosting.veiled.release_details"), b -> {
            var release = selected();
            if (release != null) Minecraft.getInstance().gui.setScreen(RoomNavigation.child(host.screen(), new MapReleaseDetails(host.screen(), release)));
        }).bounds(x + 2 * (third + 4), y, third, 20).build()).active = selected() != null && !busy;
        positionWidgets();
        update();
    }

    private void rebuildCompact(int x, int w, int top) {
        select = preview = panorama = cancel = null;
        int fifth = Math.max(1, (w - 16) / 5);
        if (!compactActions) {
            int rows = releases.size(); page = Math.min(page, Math.max(0, rows - 1));
            add(Button.builder(Component.literal("<"), b -> movePage(false, 1)).bounds(x, top, 24, 20).build())
                .active = page > 0 || fetch.hasPreviousPage();
            var release = releases.isEmpty() ? null : releases.get(page);
            add(Button.builder(Component.literal(release == null ? "" : release.displayName()), b -> {
                if (release != null) selectRow(release);
            }).bounds(x + 28, top, Math.max(1, w - 56), 20).build()).active = release != null;
            add(Button.builder(Component.literal(">"), b -> movePage(true, 1)).bounds(x + w - 24, top, 24, 20).build())
                .active = page + 1 < rows || fetch.hasNextPage();
            select = add(Button.builder(Component.translatable("hosting.veiled.select_installed"), b -> select()).bounds(x, top + 24, Math.max(1, w - 52), 20).build());
            add(Button.builder(Component.literal("..."), b -> { compactActions = true; rebuild(); }).bounds(x + w - 48, top + 24, 48, 20).build());
        } else {
            preview = add(Button.builder(Component.translatable("hosting.veiled.preview"), b -> preview()).bounds(x, top, fifth, 20).build());
            panorama = add(Button.builder(Component.translatable("panorama.veiled.preview"), b -> {
                var release = selected(); if (release != null && release.panorama() != null)
                    Minecraft.getInstance().gui.setScreen(RoomNavigation.child(host.screen(), new net.methanium.veiled.client.panorama.PanoramaPreviewScreen(host.screen(), release.panorama().reference(), false, release)));
            }).bounds(x + fifth + 4, top, fifth, 20).build());
            add(Button.builder(Component.translatable("hosting.veiled.versions"), b -> versions()).bounds(x + 2 * (fifth + 4), top, fifth, 20).build()).active = selected() != null && model.family(selected()) != null && !busy;
            add(Button.builder(Component.translatable("hosting.veiled.release_details"), b -> {
                var release = selected(); if (release != null) Minecraft.getInstance().gui.setScreen(RoomNavigation.child(host.screen(), new MapReleaseDetails(host.screen(), release)));
            }).bounds(x + 3 * (fifth + 4), top, fifth, 20).build()).active = selected() != null && !busy;
            add(Button.builder(Component.literal("<"), b -> { compactActions = false; rebuild(); }).bounds(x + 4 * (fifth + 4), top, fifth, 20).build());
            add(Button.builder(Component.translatable(clearOverrides ? "hosting.veiled.clear_overrides" : "hosting.veiled.preserve_overrides"), b -> { clearOverrides = !clearOverrides; rebuild(); })
                .bounds(x, top + 24, Math.max(1, (w - 4) / 2), 20).build()).active = launchChoice == null && !busy;
            cancel = add(Button.builder(Component.translatable(launchChoice == null ? "hosting.veiled.cancel_selection" : "hosting.veiled.repair"), b -> {
                if (launchChoice == null) ClientHostedMapProgress.cancel(); else repair();
            }).bounds(x + (w + 4) / 2, top + 24, Math.max(1, (w - 4) / 2), 20).build());
            select = Button.builder(Component.empty(), b -> {}).bounds(0, 0, 1, 1).build();
        }
    }

    private void movePage(boolean forward, int rows) {
        if (forward ? (long) (page + 1) * rows < releases.size() : page > 0) {
            page += forward ? 1 : -1;
        } else {
            showLastCataloguePage = !forward;
            fetch.turnPage(forward);
        }
        rebuild();
    }

    private void catalogueChanged() {
        if (cataloguePageRevision != fetch.pageRevision()) {
            cataloguePageRevision = fetch.pageRevision();
            page = showLastCataloguePage ? Integer.MAX_VALUE : 0;
        }
        showLastCataloguePage = false;
        if (launchChoice == null && fetch.selectedId() == null) {
            var submitted = ClientHostedMapSelection.get().intent();
            var currentHost = PrivateHosting.host();
            var committed = currentHost == null ? null : currentHost.committedAdvertisement();
            String id = submitted != null ? submitted.releaseId() : committed == null ? null : committed.releaseId();
            var selection = submitted != null ? submitted.selection() : committed == null ? null : committed.selection();
            if (submitted != null) clearOverrides = submitted.clearOverrides();
            if (id != null) fetch.select(id, selection, false);
        }
        releases = model.rows(); installed = fetch.installed();
        String warning = fetch.warning();
        status = releases.isEmpty() && !fetch.hasNextPage() && warning.equals("hosting.veiled.choose_map")
            ? "hosting.veiled.no_maps" : warning;
        rebuild();
    }

    private MapRelease selected() {
        if (fetch.selectedId() == null) return releases.isEmpty() ? null : releases.getFirst();
        return releases.stream().filter(r -> r.releaseId().equals(fetch.selectedId()) && r.selection().equals(fetch.selectedSelection()))
            .filter(r -> !fetch.selectedFromCatalogue() || model.family(r) != null).findFirst().orElse(null);
    }

    private void selectRow(MapRelease release) {
        fetch.select(release.releaseId(), release.selection(), model.family(release) != null);
        releases = model.rows();
        rebuild();
    }
    private MapCatalogueFetchController.Installation installation(MapRelease release) {
        return release == null ? MapCatalogueFetchController.Installation.REMOTE : installed.getOrDefault(release.selection().archiveSha256(), MapCatalogueFetchController.Installation.REMOTE);
    }
    private void update() {
        if (host == null || select == null) return;
        var release = selected();
        var mismatches = release == null ? List.<MapCompatibility.Mismatch>of() : release.compatibility().mismatches(HostCompatibility.current(release.compatibility().requiredStemIds()));
        boolean compatible = release != null && release.compatibility().canLoadOn(HostCompatibility.current(release.compatibility().requiredStemIds()));
        boolean trial = compatible && !mismatches.isEmpty();
        var room = ClientRoomState.view();
        var draft = SetupDashboardModel.get();
        blocker = busy ? Component.translatable("hosting.veiled.busy")
            : !Minecraft.getInstance().allowsMultiplayer() ? Component.translatable("hosting.veiled.multiplayer_disabled")
            : release == null ? Component.translatable(fetch.selectedId() == null ? "hosting.veiled.no_selected_map" : "hosting.veiled.catalogue.selection_unavailable")
            : !compatible ? Component.translatable("hosting.veiled.compatibility_mismatch", Component.translatable("hosting.veiled.compatibility." + mismatches.getFirst().category()))
            : launchChoice != null ? null
            : room == null || room.mode() != WaitingMode.PRIVATE_ROOM || room.stage() != RoomStage.WAITING || !room.capabilities().editSetup() ? Component.translatable("screen.veiled.setup.operation_pending")
            : draft.dirty() ? Component.translatable("screen.veiled.room.map_draft_blocked")
            : draft.busy() || ClientHostedMapSelection.get().busy() ? Component.translatable("screen.veiled.setup.operation_pending")
            : !ClientSetupSnapshotState.revisionsCurrent() ? Component.translatable("screen.veiled.setup.loading") : null;
        boolean cached = installation(release) == MapCatalogueFetchController.Installation.INSTALLED_VALID;
        select.setMessage(Component.translatable(ClientHostedMapSelection.get().awaitingResult() ? "hosting.veiled.retry_selection"
            : trial ? cached ? "hosting.veiled.try_version" : "hosting.veiled.download_and_try"
            : cached ? "hosting.veiled.select_installed" : "hosting.veiled.download_and_select"));
        if (launchChoice != null) select.setMessage(Component.translatable("hosting.veiled.select_installed"));
        select.active = blocker == null || launchChoice == null && ClientHostedMapSelection.get().awaitingResult();
        var explanation = blocker == null ? Component.translatable("hosting.veiled.choose_map") : blocker.copy();
        if (trial) explanation.append("\n").append(Component.translatable("hosting.veiled.compatibility_trial"));
        for (var mismatch : mismatches) explanation.append("\n").append(Component.translatable("hosting.veiled.compatibility_detail",
            Component.translatable("hosting.veiled.compatibility." + mismatch.category()), MapReleaseDetails.mismatchValue(mismatch, mismatch.required()).compact(),
            MapReleaseDetails.mismatchValue(mismatch, mismatch.installed()).compact()));
        select.setTooltip(Tooltip.create(explanation));
        if (preview != null) preview.active = !busy && release != null && release.preview() != null;
        if (panorama != null) panorama.active = !busy && release != null && release.panorama() != null;
        if (cancel != null) cancel.active = launchChoice == null ? ClientHostedMapProgress.active() && ClientHostedMapProgress.view().cancellable()
            : !busy && compatible && installation(release) != MapCatalogueFetchController.Installation.REMOTE
                && PrivateHosting.configuration().catalogueBaseUri() != null && !PrivateHosting.busy();
    }
    private void select() {
        if (launchChoice != null) {
            update(); var release = selected();
            if (blocker == null && release != null) launchChoice.accept(release);
            return;
        }
        if (ClientHostedMapSelection.get().awaitingResult()) { ClientHostedMapSelection.get().retry(); return; }
        update();
        var release = selected();
        if (blocker != null || release == null) return;
        if (ClientHostedMapSelection.get().submit(release, clearOverrides)) status = "hosting.veiled.selecting";
        update();
    }
    private void versions() {
        var release = selected(); if (release == null) return;
        var family = model.family(release); if (family == null) return;
        var screen = host.screen();
        Minecraft.getInstance().gui.setScreen(RoomNavigation.child(screen, new MapVersionsScreen(screen, family, version -> {
            var chosen = version.release();
            model.choose(family, version);
            fetch.select(chosen.releaseId(), chosen.selection(), true);
            releases = model.rows();
        })));
    }
    private void repair() {
        var release = selected();
        if (release == null || busy || installation(release) == MapCatalogueFetchController.Installation.REMOTE
                || PrivateHosting.configuration().catalogueBaseUri() == null || PrivateHosting.busy()) return;
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        contentCancelled = cancelled;
        if (contentWork != null) contentWork.close();
        var resources = new net.methanium.veiled.hosting.transport.OwnedResources();
        contentWork = resources;
        busy = true; status = "hosting.veiled.state.installing"; update();
        long request = ++generation;
        PrivateHosting.content().supply(() -> {
            var expected = HostCompatibility.current(release.compatibility().requiredStemIds());
            if (!release.compatibility().canLoadOn(expected)) throw new java.io.IOException("Incompatible map release");
            try (var catalogue = new net.methanium.veiled.hosting.catalogue.PublishedCatalogue(PrivateHosting.configuration().catalogueBaseUri())) {
                resources.own(catalogue);
                var pinned = catalogue.authenticate(release);
                try (var lease = PrivateHosting.packages().acquire(pinned.selection(), expected)) { return pinned.selection(); }
                catch (java.io.IOException damaged) {
                    if (cancelled.get()) throw new java.util.concurrent.CancellationException();
                    try (var installer = new net.methanium.veiled.map.packageio.MapPackageInstaller(PrivateHosting.configuration().catalogueBaseUri(), PrivateHosting.packageRoot(), PrivateHosting.packages())) {
                        resources.own(installer);
                        try (var prepared = installer.prepare(pinned, expected, cancelled::get, ignored -> {}, ignored -> {})) {
                            if (cancelled.get()) throw new java.util.concurrent.CancellationException();
                            PrivateHosting.packages().repairValidated(prepared, pinned, expected);
                            try (var verified = PrivateHosting.packages().acquire(pinned.selection(), expected)) { return verified.selection(); }
                        }
                    }
                }
            }
        }).whenComplete((selection, failure) -> Minecraft.getInstance().execute(() -> {
            if (request != generation || cancelled.get()) return;
            contentCancelled = null; busy = false;
            status = failure == null ? "hosting.veiled.choose_map" : "hosting.veiled.install_failed";
            if (failure == null) fetch.refreshLocal(); else update();
        }));
    }
    private void preview() {
        var release = selected(); if (release == null || release.preview() == null || busy) return;
        if (contentWork != null) contentWork.close();
        var resources = new net.methanium.veiled.hosting.transport.OwnedResources(); contentWork = resources;
        long request = ++generation; busy = true; update();
        var screen = host.screen();
        boolean paged = CartographyPreviewPages.ROOT_PATH.equals(release.preview().path());
        PrivateHosting.content().supply(() -> {
            if (installation(release) == MapCatalogueFetchController.Installation.INSTALLED_VALID) {
                if (paged) {
                    var lease = resources.own(PrivateHosting.packages().acquire(release.selection(),
                        HostCompatibility.current(release.compatibility().requiredStemIds())));
                    return lease.definition().cartography();
                }
                try (var lease = PrivateHosting.packages().acquire(release.selection(), HostCompatibility.current(release.compatibility().requiredStemIds()))) {
                    var path = lease.root().resolve(release.preview().path());
                    if (release.preview().bytes() > net.methanium.veiled.map.cartography.validation.CartographyLimits.DOCUMENT_BYTES)
                        throw new java.io.IOException("Preview size limit");
                    try (var input = java.nio.file.Files.newInputStream(path)) {
                        return net.methanium.veiled.network.codec.cartography.CartographyCodec.readVerified(input,
                            new net.methanium.veiled.network.codec.cartography.CartographyCodec.Content(
                                release.preview().bytes(), release.preview().sha256()));
                    }
                }
            }
            if (PrivateHosting.configuration().catalogueBaseUri() == null) throw new java.io.IOException("Catalogue unavailable");
            var catalogue = resources.own(new net.methanium.veiled.hosting.catalogue.PublishedCatalogue(
                PrivateHosting.configuration().catalogueBaseUri()));
            return paged ? resources.own(catalogue.openPagedPreview(release)).document() : catalogue.preview(release);
        }).whenComplete((document, failure) -> Minecraft.getInstance().execute(() -> {
            if (request != generation || host == null || host.screen() != screen || Minecraft.getInstance().gui.screen() != screen) {
                resources.close();
                return;
            }
            contentWork = null;
            busy = false;
            if (failure != null) {
                resources.close();
                status = "hosting.veiled.preview_failed";
                update();
                return;
            }
            var viewer = net.methanium.veiled.client.screen.cartography.viewer.CartographyPanel.catalogue(document,
                release.preview().sha256(), screen, paged, resources::close);
            var client = Minecraft.getInstance();
            client.gui.setScreen(RoomNavigation.child(screen, viewer));
            if (client.gui.screen() != viewer) resources.close();
        }));
    }
    @Override public void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (host == null || contentHeight + 12 > host.body().height()) return;
        var font = Minecraft.getInstance().font;
        Component line = ClientHostedMapProgress.active() ? ClientHostedMapProgress.label() : Component.translatable(status);
        if (blocker != null && !ClientHostedMapProgress.active()) line = line.copy().append(" · ").append(blocker);
        var lines = font.split(line, host.body().width());
        if (!lines.isEmpty()) graphics.text(font, lines.getFirst(), host.body().left(), host.body().bottom() - font.lineHeight, 0xFFFFFFFF, false);
    }
    private void positionWidgets() {
        contentHeight = widgets.stream().mapToInt(widget -> widgetTops.get(widget) + widget.getHeight()).max().orElse(0);
        scroll.clamp(contentHeight, host.body().height());
        for (var widget : widgets) host.position(widget, widgetTops.get(widget) - scroll.offset());
    }

    @Override public boolean scroll(double amount) {
        if (host == null || !scroll.scroll(amount, contentHeight, host.body().height())) return false;
        positionWidgets();
        return true;
    }
    @Override public void refresh() { rebuild(); }
    @Override public void tick() {
        var selection = ClientHostedMapSelection.get();
        var result = selection.result();
        if (result != null) {
            status = result.status() == SetupApplyResultPayload.Status.APPLIED ? (selection.busy() ? "hosting.veiled.selecting" : "hosting.veiled.selection_committed")
                : result.errorKey().isEmpty() ? "hosting.veiled.selection_failed" : result.errorKey();
        } else if (!selection.diagnostic().isEmpty()) {
            status = selection.diagnostic();
        } else if (selection.awaitingResult()) {
            status = "hosting.veiled.selecting";
        }
        update();
    }
    @Override public void unmount() {
        fetch.detach(catalogueListener);
        generation++; busy = false;
        if (contentCancelled != null) { contentCancelled.set(true); contentCancelled = null; }
        if (contentWork != null) { contentWork.close(); contentWork = null; }
        if (host != null) widgets.forEach(host.remove());
        widgets.clear(); widgetTops.clear(); host = null;
    }
    @Override public void close() { unmount(); if (launchChoice != null) fetch.close(); }
}
