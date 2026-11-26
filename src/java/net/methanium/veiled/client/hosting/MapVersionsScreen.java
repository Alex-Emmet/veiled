package net.methanium.veiled.client.hosting;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.methanium.veiled.client.diagnostics.WorkOutcome;
import net.methanium.veiled.hosting.catalogue.PublishedCatalogue;
import net.methanium.veiled.hosting.catalogue.release.IndexedMapRelease;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.transport.OwnedResources;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class MapVersionsScreen extends Screen {
    private final Screen parent;
    private final MapFamily family;
    private final Consumer<IndexedMapRelease> selected;
    private PublishedCatalogue.HistoryPage history = new PublishedCatalogue.HistoryPage(List.of(), null, null);
    private WorldIoExecutor.CancellableSubmission<PublishedCatalogue.HistoryPage> pending;
    private int page;
    private String status;

    MapVersionsScreen(Screen parent, MapFamily family, Consumer<IndexedMapRelease> selected) {
        super(Component.translatable("hosting.veiled.versions"));
        this.parent = parent;
        this.family = family;
        this.selected = selected;
    }

    @Override protected void init() {
        int rows = visibleRows();
        int w = Math.min(360, width - 16), x = (width - w) / 2;
        var versions = history.versions();
        page = Math.min(page, Math.max(0, (versions.size() - 1) / rows));
        int first = page * rows;
        for (int i = first; i < Math.min(versions.size(), first + rows); i++) {
            var version = versions.get(i);
            addRenderableWidget(Button.builder(Component.literal(version.versionLabel() + " · " + version.release().archiveBytes() / 1024 + " KiB"), b -> {
                selected.accept(version);
                onClose();
            }).bounds(x, 16 + (i - first) * 24, w, 20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("<"), b -> page(false)).bounds(x, height - 28, 40, 20).build())
            .active = pending == null && (page > 0 || history.previousCursor() != null);
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), b -> onClose()).bounds(x + 44, height - 28, w - 88, 20).build());
        addRenderableWidget(Button.builder(Component.literal(">"), b -> page(true)).bounds(x + w - 40, height - 28, 40, 20).build())
            .active = pending == null && (first + rows < versions.size() || history.nextCursor() != null);
    }

    private int visibleRows() { return Math.max(1, (height - 64) / 24); }

    @Override public void tick() {
        if (status == null && history.versions().isEmpty() && pending == null) load(null, false);
    }

    private void page(boolean forward) {
        if (forward ? (page + 1) * visibleRows() < history.versions().size() : page > 0) {
            page += forward ? 1 : -1;
        } else {
            load(forward ? history.nextCursor() : history.previousCursor(), !forward);
        }
        rebuildWidgets();
    }

    private void load(String cursor, boolean lastPage) {
        status = "hosting.veiled.loading_maps";
        var resources = new OwnedResources();
        var submission = PrivateHosting.content().submitCancellable(() -> {
            try (var catalogue = new PublishedCatalogue(PrivateHosting.configuration().catalogueBaseUri())) {
                resources.own(catalogue);
                var result = catalogue.familyVersions(cursor, family.key());
                var versions = new ArrayList<IndexedMapRelease>(result.versions().size());
                for (var version : result.versions()) {
                    var release = version.release();
                    try {
                        var installed = PrivateHosting.packages().installed(release.selection());
                        if (installed != null) {
                            if (!installed.equals(release)) throw new IOException("Installed release descriptor differs from catalogue provenance");
                            PrivateHosting.packages().rememberProvenance(new MapFamily(family.key(), family.displayName(), List.of(version)), release);
                        }
                        versions.add(version);
                    } catch (IOException invalid) {
                        net.methanium.veiled.Veiled.LOGGER.debug("Installed map provenance could not be verified for {}", release.releaseId(), invalid);
                    }
                }
                return new PublishedCatalogue.HistoryPage(List.copyOf(versions), result.previousCursor(), result.nextCursor());
            }
        }, resources::close);
        pending = submission;
        submission.completion().whenComplete((result, failure) -> minecraft.execute(() -> {
            if (pending != submission || minecraft.gui.screen() != this) return;
            pending = null;
            if (failure != null) {
                if (cursor != null && WorkOutcome.unwrap(failure) instanceof PublishedCatalogue.RevisionChanged) {
                    history = new PublishedCatalogue.HistoryPage(List.of(), null, null);
                    page = 0;
                    load(null, false);
                } else {
                    status = "hosting.veiled.catalogue_offline";
                }
            } else {
                history = result;
                page = lastPage ? Math.max(0, (result.versions().size() - 1) / visibleRows()) : 0;
                status = result.versions().isEmpty() ? "hosting.veiled.no_maps" : null;
            }
            rebuildWidgets();
        }));
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (status != null) graphics.centeredText(font, Component.translatable(status), width / 2, height - 45, 0xFFFFFFFF);
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }

    @Override public void removed() {
        if (pending != null) {
            var submission = pending;
            pending = null;
            submission.cancel();
        }
    }

    @Override public boolean isPauseScreen() { return false; }
}
