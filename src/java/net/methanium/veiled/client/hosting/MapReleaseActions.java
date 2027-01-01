package net.methanium.veiled.client.hosting;

import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.PublishedCatalogue;
import net.methanium.veiled.hosting.catalogue.archive.CartographyPreviewPages;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.hosting.transport.OwnedResources;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** Previews and repairs of one release, cancelled when their page closes. */
final class MapReleaseActions implements AutoCloseable {
    private final Screen screen;
    private OwnedResources work;
    private AtomicBoolean cancelled;
    private boolean busy;
    private String status;
    private long generation;

    MapReleaseActions(Screen screen) { this.screen = screen; }

    boolean busy() { return busy; }
    String status() { return status; }

    void repair(MapRelease release, Runnable repaired) {
        if (busy || PrivateHosting.configuration().catalogueBaseUri() == null || PrivateHosting.busy()) return;
        var stop = new AtomicBoolean();
        cancelled = stop;
        var resources = start("hosting.veiled.state.installing");
        long request = generation;
        PrivateHosting.content().supply(() -> {
            var expected = HostCompatibility.current(release.compatibility().requiredStemIds());
            if (!release.compatibility().canLoadOn(expected)) throw new java.io.IOException("Incompatible map release");
            try (var catalogue = new PublishedCatalogue(PrivateHosting.configuration().catalogueBaseUri())) {
                resources.own(catalogue);
                var pinned = catalogue.authenticate(release);
                try (var lease = PrivateHosting.packages().acquire(pinned.selection(), expected)) { return lease.selection(); }
                catch (java.io.IOException damaged) {
                    if (stop.get()) throw new CancellationException();
                    try (var installer = new net.methanium.veiled.map.packageio.MapPackageInstaller(PrivateHosting.configuration().catalogueBaseUri(),
                            PrivateHosting.packageRoot(), PrivateHosting.packages())) {
                        resources.own(installer);
                        try (var prepared = installer.prepare(pinned, expected, stop::get, ignored -> {}, ignored -> {})) {
                            if (stop.get()) throw new CancellationException();
                            PrivateHosting.packages().repairValidated(prepared, pinned, expected);
                            try (var verified = PrivateHosting.packages().acquire(pinned.selection(), expected)) { return verified.selection(); }
                        }
                    }
                }
            }
        }).whenComplete((selection, failure) -> Minecraft.getInstance().execute(() -> {
            if (request != generation || stop.get()) return;
            cancelled = null;
            busy = false;
            status = failure == null ? "lobby.veiled.map.files_fine" : "hosting.veiled.install_failed";
            if (failure == null) repaired.run();
        }));
    }

    void preview(MapRelease release) {
        if (release.preview() == null || busy) return;
        var resources = start("lobby.veiled.map.opening_preview");
        long request = generation;
        boolean paged = CartographyPreviewPages.ROOT_PATH.equals(release.preview().path());
        PrivateHosting.content().supply(() -> {
            if (PrivateHosting.packages().installed(release.selection()) != null) {
                var lease = PrivateHosting.packages().acquire(release.selection(), HostCompatibility.current(release.compatibility().requiredStemIds()));
                resources.own(lease);
                return lease.definition().cartography();
            }
            if (PrivateHosting.configuration().catalogueBaseUri() == null) throw new java.io.IOException("Catalogue unavailable");
            var catalogue = resources.own(new PublishedCatalogue(PrivateHosting.configuration().catalogueBaseUri()));
            return paged ? resources.own(catalogue.openPagedPreview(release)).document() : catalogue.preview(release);
        }).whenComplete((document, failure) -> Minecraft.getInstance().execute(() -> {
            var client = Minecraft.getInstance();
            if (request != generation || client.gui.screen() != screen) {
                resources.close();
                return;
            }
            work = null;
            busy = false;
            status = failure == null ? null : "hosting.veiled.preview_failed";
            if (failure != null) {
                resources.close();
                return;
            }
            var viewer = net.methanium.veiled.client.screen.cartography.viewer.CartographyPanel.catalogue(document,
                release.preview().sha256(), screen, paged, resources::close);
            client.gui.setScreen(RoomNavigation.child(screen, viewer));
            if (client.gui.screen() != viewer) resources.close();
        }));
    }

    private OwnedResources start(String shown) {
        if (work != null) work.close();
        var resources = new OwnedResources();
        work = resources;
        generation++;
        busy = true;
        status = shown;
        return resources;
    }

    @Override public void close() {
        generation++;
        busy = false;
        status = null;
        if (cancelled != null) cancelled.set(true);
        cancelled = null;
        if (work != null) work.close();
        work = null;
    }
}
