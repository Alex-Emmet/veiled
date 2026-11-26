package net.methanium.veiled.server.lobby;

import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactCodec;
import net.methanium.veiled.server.lobby.content.HostContentSnapshot;
import net.methanium.veiled.server.lobby.content.LobbyContentCompatibility;
import net.methanium.veiled.server.lobby.content.LobbyContentIssue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class PrimaryLobbyCompatibility {
    public record Problem(String code, String subject) {}

    public static final class Rejected extends IOException {
        private final List<Problem> problems;

        Rejected(List<Problem> problems) {
            super(problems.toString());
            this.problems = List.copyOf(problems);
        }

        public List<Problem> problems() { return problems; }
    }

    private PrimaryLobbyCompatibility() {}

    public static void require(PrimaryLobbyHostContract host, LobbyRelease release, String stemSourceId)
            throws Rejected {
        require(host, null, release, stemSourceId);
    }

    public static void require(PrimaryLobbyHostContract host, HostContentSnapshot content, LobbyRelease release,
            String stemSourceId) throws Rejected {
        var problems = new ArrayList<Problem>();
        if (!host.primaryStem().equals(stemSourceId)) {
            problems.add(new Problem("lobby.compatibility.primary_stem", stemSourceId));
        }
        var map = release.definition();
        var bounds = map.verticalBounds();
        if (bounds.minY() < host.minY() || bounds.maxY() >= (long) host.minY() + host.height()) {
            problems.add(new Problem("lobby.compatibility.vertical_bounds", map.id()));
        }
        if (map.daySpawn() == null || !bounds.contains(map.daySpawn())) {
            problems.add(new Problem("lobby.compatibility.spawn_bounds", map.id()));
        }
        if (release.compatibility() != null && (!host.adapterContract().equals(release.primaryAdapterPolicy())
                || !release.compatibility().canLoadOn(installedCompatibility(host.mapCompatibility(), release)))) {
            problems.add(new Problem("lobby.compatibility.release_contract", release.releaseId()));
        }
        for (var issue : LobbyContentCompatibility.compare(release.contentRequirements(), content)) {
            if (issue.kind() == LobbyContentIssue.Kind.LEGACY_CONTENT_UNVERIFIED) {
                net.methanium.veiled.Veiled.LOGGER.warn("{} for lobby release {}", issue.kind(), release.releaseId());
            } else {
                problems.add(new Problem("lobby.compatibility.content." + issue.kind().name().toLowerCase(Locale.ROOT),
                    issue.subject()));
            }
        }
        if (!problems.isEmpty()) throw new Rejected(problems);
    }

    private static MapCompatibility installedCompatibility(MapCompatibility installed, LobbyRelease release) {
        int format = release.compatibility().navigationFormat();
        if (release.format() < LobbyRelease.PUBLICATION_FORMAT
                && installed.navigationFormat() == PagedNavigationFile.STABLE_DESTINATION_FORMAT
                && format != PagedNavigationFile.STABLE_DESTINATION_FORMAT
                && (format == NavigationArtifactCodec.FORMAT_VERSION || PagedNavigationFile.supports(format))) {
            return installed.withNavigationFormat(format);
        }
        return installed;
    }
}
