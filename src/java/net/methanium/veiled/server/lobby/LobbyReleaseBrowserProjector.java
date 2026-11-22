package net.methanium.veiled.server.lobby;

import java.util.ArrayList;
import java.util.Optional;
import net.methanium.veiled.network.view.setup.room.LobbyReleasePage;
import net.methanium.veiled.network.view.setup.room.LobbyReleasePage.Identity;
import net.methanium.veiled.network.view.setup.room.LobbyReleasePage.Row;

public final class LobbyReleaseBrowserProjector {
    private LobbyReleaseBrowserProjector() {}

    public static LobbyReleasePage view(LobbyReleaseAdministration administration, LobbyStatus status, int requestedPage,
            boolean waiting) {
        var snapshot = administration.inventory();
        int pages = Math.max(1, Math.ceilDiv(snapshot.entries().size(), LobbyReleasePage.PAGE_SIZE));
        int page = Math.min(requestedPage, pages);
        int start = (page - 1) * LobbyReleasePage.PAGE_SIZE;
        int end = Math.min(start + LobbyReleasePage.PAGE_SIZE, snapshot.entries().size());
        var rows = new ArrayList<Row>(end - start);
        var selection = administration.selectionStatus();
        var target = selection.confirmed().release();
        var retained = administration.retainedDeployments();
        boolean mayChange = waiting && !selection.busy() && selection.unresolvedOperation().isEmpty();
        boolean mayRetire = mayChange && snapshot.complete() && administration.retentionComplete()
            && administration.unresolvedRetirement().isEmpty();
        for (var entry : snapshot.entries().subList(start, end)) {
            var identity = entry.identity();
            if (identity == null || identity.templateId().length() > 255) {
                rows.add(new Row(Optional.empty(), "", 0, 0, false, false, false, false, false, false,
                    Optional.ofNullable(entry.incidentId())));
                continue;
            }

            String id = identity.releaseId();
            boolean selected = target.filter(id::equals).isPresent();
            boolean installed = id.equals(status.installedRelease());
            boolean ready = id.equals(status.readyRelease());
            boolean stable = id.equals(status.stableRelease());
            boolean protectedRelease = selected || installed || stable || retained.stream().anyMatch(release -> id.equals(release.releaseId()));
            rows.add(new Row(Optional.of(new Identity(id, identity.releaseManifestSha256())), identity.templateId(),
                identity.metadataRevision(), identity.artifactRevision(), selected, installed, ready, stable, mayChange,
                mayRetire && !protectedRelease && !administration.activelyPinned(identity), Optional.empty()));
        }

        return new LobbyReleasePage(snapshot.generation(), page, pages, snapshot.complete(), rows, administration.unresolvedRetirement());
    }
}
