package net.methanium.veiled.client.hosting;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.client.diagnostics.WorkOutcome;
import net.methanium.veiled.hosting.catalogue.PublishedCatalogue;
import net.methanium.veiled.hosting.catalogue.release.IndexedMapRelease;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.transport.OwnedResources;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.minecraft.client.Minecraft;

/** Loads the published versions of one map, one catalogue page at a time. */
final class MapVersions implements AutoCloseable {
    private final MapFamily family;
    private PublishedCatalogue.HistoryPage history = new PublishedCatalogue.HistoryPage(List.of(), null, null);
    private WorldIoExecutor.CancellableSubmission<PublishedCatalogue.HistoryPage> pending;
    private String status;
    private int revision;

    MapVersions(MapFamily family) {
        this.family = family;
        load(null);
    }

    MapFamily family() { return family; }
    List<IndexedMapRelease> versions() { return history.versions(); }
    String status() { return status; }
    int revision() { return revision; }
    boolean hasNext() { return pending == null && history.nextCursor() != null; }
    boolean hasPrevious() { return pending == null && history.previousCursor() != null; }
    void turn(boolean forward) { load(forward ? history.nextCursor() : history.previousCursor()); }

    private void load(String cursor) {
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
        submission.completion().whenComplete((result, failure) -> Minecraft.getInstance().execute(() -> {
            if (pending != submission) return;
            pending = null;
            if (failure == null) {
                history = result;
                revision++;
                status = result.versions().isEmpty() ? "hosting.veiled.no_maps" : null;
            } else if (cursor != null && WorkOutcome.unwrap(failure) instanceof PublishedCatalogue.RevisionChanged) load(null);
            else status = "hosting.veiled.catalogue_offline";
        }));
    }

    @Override public void close() {
        var submission = pending;
        pending = null;
        if (submission != null) submission.cancel();
    }
}
