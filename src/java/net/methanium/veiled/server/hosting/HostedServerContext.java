package net.methanium.veiled.server.hosting;

import net.methanium.veiled.hosting.protocol.session.SessionKey;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.HostingConfiguration.AdmissionLimits;
import net.methanium.veiled.hosting.VeiledStoragePaths;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;

public record HostedServerContext(SessionKey session, UUID owner, VeiledStoragePaths storage,
        java.util.concurrent.atomic.AtomicReference<HostedAccess> access, AdmissionLimits admissionLimits, InstalledPackageRegistry.Lease source,java.util.Set<UUID> approvedPlayers,
        net.methanium.veiled.hosting.HostLaunchRequest launch, UUID expectedCommit, RoomProfileRepository.ProfileLease profileLease,
        java.util.concurrent.atomic.AtomicReference<HostedMapAdvertisement> advertisement) {
    public HostedServerContext {
        Objects.requireNonNull(session);
        Objects.requireNonNull(owner);
        Objects.requireNonNull(storage);
        Objects.requireNonNull(access.get());
        Objects.requireNonNull(admissionLimits);
        Objects.requireNonNull(source);
        Objects.requireNonNull(launch);
        Objects.requireNonNull(profileLease);
        Objects.requireNonNull(advertisement);
        approvedPlayers=java.util.Set.copyOf(approvedPlayers);
        if (!source.root().equals(storage.installedPackages().resolve(source.selection().archiveSha256()))) {
            throw new IllegalArgumentException("Source lease does not match package storage");
        }
    }
    public InstalledMapSelection selectedMap() { return source.selection(); }
}
