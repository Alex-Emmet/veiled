package net.methanium.veiled.server.hosting;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.VeiledStoragePaths;
import net.methanium.veiled.hosting.catalogue.InstalledMapSelection;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;

public record HostedServerContext(SessionKey session, UUID owner, VeiledStoragePaths storage, SharingMode sharingMode,
        AdmissionPolicy admissionPolicy, InstalledPackageRegistry.Lease source,java.util.Set<UUID> approvedPlayers) {
    public HostedServerContext {
        Objects.requireNonNull(session);
        Objects.requireNonNull(owner);
        Objects.requireNonNull(storage);
        Objects.requireNonNull(sharingMode);
        Objects.requireNonNull(admissionPolicy);
        Objects.requireNonNull(source);
        approvedPlayers=java.util.Set.copyOf(approvedPlayers);
        if (!source.root().equals(storage.installedPackages().resolve(source.selection().archiveSha256()))) {
            throw new IllegalArgumentException("Source lease does not match package storage");
        }
    }
    public InstalledMapSelection selectedMap() { return source.selection(); }
}
