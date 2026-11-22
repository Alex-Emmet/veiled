package net.methanium.veiled.network.view.setup.room;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record LobbyReleasePage(long generation, int page, int pageCount, boolean complete, List<Row> rows,
        Optional<UUID> unresolvedRetirement) {
    public static final int PAGE_SIZE = 25;

    public LobbyReleasePage {
        rows = List.copyOf(rows);
        Objects.requireNonNull(unresolvedRetirement);
        if (generation < 0 || page < 1 || pageCount < page || rows.size() > PAGE_SIZE) {
            throw new IllegalArgumentException("Invalid lobby release page");
        }
    }

    public record Identity(String releaseId, String digest) {
        public Identity {
            if (!releaseId.matches("[a-z0-9][a-z0-9._-]*") || releaseId.length() > LobbyAdminView.MAX_RELEASE_ID
                    || !digest.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid lobby release identity");
        }
    }

    public record Row(Optional<Identity> identity, String templateId, long metadataRevision, long artifactRevision,
            boolean selected, boolean installed, boolean ready, boolean stable, boolean canSelect, boolean canRetire,
            Optional<UUID> incident) {
        public Row {
            Objects.requireNonNull(identity);
            Objects.requireNonNull(incident);
            if (templateId.length() > 255 || identity.isPresent() && (templateId.isBlank() || metadataRevision < 1 || artifactRevision < 1)
                    || identity.isEmpty() && (!templateId.isEmpty() || metadataRevision != 0 || artifactRevision != 0
                        || selected || installed || ready || stable || canSelect || canRetire)) {
                throw new IllegalArgumentException("Invalid lobby release row");
            }
        }
    }
}
