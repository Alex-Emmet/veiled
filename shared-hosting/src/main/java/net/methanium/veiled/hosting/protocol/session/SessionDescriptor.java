package net.methanium.veiled.hosting.protocol.session;

import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.protocol.admission.JoinReadiness;

import java.time.Instant;
import java.util.Objects;

public record SessionDescriptor(SessionKey key, String hostDisplayName, Compatibility compatibility,
        JoinReadiness readiness, String mapDisplayName, String archiveSha256, boolean acceptingPlayers, Instant leaseExpiresAt) {
    public SessionDescriptor {
        Objects.requireNonNull(key);
        Objects.requireNonNull(compatibility);
        Objects.requireNonNull(readiness);
        Objects.requireNonNull(leaseExpiresAt);
        net.methanium.veiled.hosting.catalogue.archive.PackagePaths.requireHash(archiveSha256);
        for (String name : new String[] {hostDisplayName, mapDisplayName}) {
            if (name == null || name.isBlank() || name.length() > 128
                    || name.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Invalid display name");
        }
    }
}
