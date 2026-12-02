package net.methanium.veiled.hosting.catalogue.release;

import java.util.Objects;

public record IndexedMapRelease(MapRelease release, String versionLabel, long publicationSequence, boolean preferred, long expandedBytes) {
    public IndexedMapRelease {
        Objects.requireNonNull(release);
        if (versionLabel == null || versionLabel.isBlank() || versionLabel.length() > 128
                || versionLabel.codePoints().anyMatch(Character::isISOControl) || publicationSequence < 1
                || expandedBytes < 1)
            throw new IllegalArgumentException("Invalid indexed release");
    }
}
