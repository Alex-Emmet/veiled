package net.methanium.veiled.server.hosting;

import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.*;

public record HostedMapAdvertisement(UUID roomEpoch,long selectionRevision,String releaseId,String displayName,InstalledMapSelection selection) {
    public HostedMapAdvertisement {
        Objects.requireNonNull(roomEpoch);Objects.requireNonNull(selection);PackagePaths.requireId(releaseId);
        if(selectionRevision<0 || displayName==null || displayName.isBlank() || displayName.length()>128
            || displayName.codePoints().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Invalid committed advertisement");
    }
}
