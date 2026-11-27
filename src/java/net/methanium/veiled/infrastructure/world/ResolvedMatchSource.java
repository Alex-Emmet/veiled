package net.methanium.veiled.infrastructure.world;

import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.PublishedNavigationInput;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;

public final class ResolvedMatchSource implements AutoCloseable {
    private static final class Files {
        final String namespace;
        final UUID publicationId;
        final MapDefinition definition;
        final WorldTemplateStore templates;
        final AcousticArtifactStore acoustics;
        final PublishedNavigationInput navigation;
        final Runnable release;
        int users = 1;

        Files(String namespace, UUID publicationId, MapDefinition definition, Path worlds, PublishedNavigationInput navigation, Runnable release) {
            this.namespace = namespace;
            this.publicationId = publicationId;
            this.definition = definition;
            this.templates = WorldTemplateStore.readOnly(worlds.resolve("templates"));
            this.acoustics = AcousticArtifactStore.readOnly(worlds.resolve("acoustics"));
            this.navigation = navigation;
            this.release = release;
        }
    }

    private final Files files;
    private boolean closed;
    private boolean releasePending;
    private boolean releasing;

    public ResolvedMatchSource(InstalledPackageRegistry.Lease lease) {
        this(new Files(Objects.requireNonNull(lease).selection().archiveSha256(), null, lease.definition(),
            lease.root().resolve("payload/worlds"), lease.navigation(), lease::close));
    }

    ResolvedMatchSource(UUID publicationId, MapDefinition definition, Path worlds, PublishedNavigationInput navigation, Runnable release) {
        this(new Files("publication:" + publicationId, publicationId, definition, worlds, navigation, release));
    }

    private ResolvedMatchSource(Files files) {
        this.files = files;
    }

    public String namespace() { return files.namespace; }
    public UUID publicationId() { return files.publicationId; }
    public MapDefinition definition() { return files.definition; }
    public WorldTemplateStore templates() { return files.templates; }
    public AcousticArtifactStore acoustics() { return files.acoustics; }
    public PublishedNavigationInput navigation() { return files.navigation; }

    public boolean hasMatchTemplate() {
        var definition = files.definition;
        boolean present = files.templates.matchVariants().exists(definition.worldTemplateId(), definition.artifactRevision());
        if (!present && files.publicationId != null) {
            throw new IllegalStateException("Materialized publication is missing its match template");
        }
        return present;
    }

    public ResolvedMatchSource retain() {
        synchronized (files) {
            if (closed) throw new IllegalStateException("Match source lease is closed");
            files.users++;
            return new ResolvedMatchSource(files);
        }
    }

    @Override public void close() {
        synchronized (files) {
            if (!closed) {
                closed = true;
                releasePending = --files.users == 0;
            }
            if (!releasePending || releasing) return;
            releasing = true;
        }

        boolean settled = false;
        try {
            files.release.run();
            settled = true;
        } finally {
            synchronized (files) {
                if (settled) releasePending = false;
                releasing = false;
            }
        }
    }
}
