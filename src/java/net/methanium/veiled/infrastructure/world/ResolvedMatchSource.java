package net.methanium.veiled.infrastructure.world;

import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;

import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;

/** One validated release. Ownership is transferred to the world host on creation. */
public final class ResolvedMatchSource implements AutoCloseable {
    private final InstalledPackageRegistry.Lease lease;
    private final WorldTemplateStore templates;
    private final AcousticArtifactStore acoustics;

    public ResolvedMatchSource(InstalledPackageRegistry.Lease lease) {
        this.lease = java.util.Objects.requireNonNull(lease);
        var worlds = lease.root().resolve("payload/worlds");
        templates = WorldTemplateStore.readOnly(worlds.resolve("templates"));
        acoustics = AcousticArtifactStore.readOnly(worlds.resolve("acoustics"));
    }

    public String namespace() { return lease.selection().archiveSha256(); }
    public MapDefinition definition() { return lease.definition(); }
    public WorldTemplateStore templates() { return templates; }
    public AcousticArtifactStore acoustics() { return acoustics; }
    public InstalledPackageRegistry.Lease retain() { return lease.retain(); }
    @Override public void close() { lease.close(); }
}
