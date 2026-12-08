package net.methanium.veiled.infrastructure.world;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.navigation.storage.PublishedNavigationInput;
import net.methanium.veiled.infrastructure.world.compilation.RuntimePreparationCompiler;
import net.methanium.veiled.infrastructure.world.compilation.RuntimePreparationPublication;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;
import net.methanium.veiled.map.publication.PublicationProducts;
import net.methanium.veiled.map.publication.PublishedOpticalEvidence;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.PublicationLease;
import net.methanium.veiled.server.presentation.PublishedOpticalHints;

public final class ResolvedMatchSource implements AutoCloseable {
    private static final class Files {
        final String namespace;
        final UUID publicationId;
        final MapDefinition definition;
        final WorldTemplateStore templates;
        final AcousticArtifactStore acoustics;
        final PublishedNavigationInput navigation;
        final PublicationLease publication;
        final PublicationProducts products;
        final long navigationRevision;
        final RuntimePreparationCompiler.Plan runtimePreparation;
        final PublishedOpticalHints opticalHints;
        final Supplier<CompletableFuture<Void>> release;
        int users = 1;

        Files(String namespace, UUID publicationId, MapDefinition definition, Path worlds, PublishedNavigationInput navigation,
                PublicationLease publication, PublicationProducts products, long navigationRevision, RuntimePreparationCompiler.Plan runtimePreparation,
                PublishedOpticalEvidence optical, Supplier<CompletableFuture<Void>> release) {
            this.namespace = namespace;
            this.publicationId = publicationId;
            this.definition = definition;
            this.templates = WorldTemplateStore.readOnly(worlds.resolve("templates"));
            this.acoustics = AcousticArtifactStore.readOnly(worlds.resolve("acoustics"));
            this.navigation = navigation;
            this.publication = publication;
            this.products = products;
            this.navigationRevision = navigationRevision;
            this.runtimePreparation = runtimePreparation;
            this.opticalHints = PublishedOpticalHints.prepare(publicationId, optical,
                products == null ? null : products.find(ArtifactKind.OPTICAL));
            this.release = release;
        }
    }

    private final Files files;
    private boolean closed;
    private boolean releasePending;
    private CompletableFuture<Void> releaseReceipt;

    public ResolvedMatchSource(InstalledPackageRegistry.Lease lease) {
        this(new Files(Objects.requireNonNull(lease).selection().archiveSha256(), null, lease.definition(),
            lease.root().resolve("payload/worlds"), lease.navigation(), null, null, lease.navigationRevision(),
            lease.runtimePreparation(), PublishedOpticalEvidence.UNPUBLISHED, lease::requestRelease));
    }

    ResolvedMatchSource(UUID publicationId, MapDefinition definition, Path worlds, PublishedNavigationInput navigation,
            PublicationLease publication, PublicationProducts products, PublishedOpticalEvidence optical, Runnable release) {
        this(new Files("publication:" + publicationId, publicationId, definition, worlds, navigation, publication, products,
            definition.artifactRevision(), null, optical, () -> {
                release.run();
                return CompletableFuture.completedFuture(null);
            }));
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
    public PublicationProducts products() { return files.products; }
    public PublishedOpticalHints opticalHints() { return files.opticalHints; }

    public long encodedRevision(ArtifactKind kind) {
        var product = files.products == null ? null : files.products.find(kind);
        if (product != null) return product.encodedRevision();
        return kind == ArtifactKind.NAVIGATION ? files.navigationRevision : files.definition.artifactRevision();
    }

    public WorldSource.Template worldSource(boolean matchVariant) {
        return new WorldSource.Template(files.definition.worldTemplateId(), encodedRevision(ArtifactKind.MATCH_TEMPLATE),
            false, matchVariant, files.templates);
    }

    public RuntimePreparationCompiler.Plan runtimePreparation(AcousticTopology topology, IoCancellation cancellation) throws IOException {
        return files.publication == null ? files.runtimePreparation
            : RuntimePreparationPublication.read(files.publication, files.definition, topology, cancellation);
    }

    public boolean hasMatchTemplate() {
        var definition = files.definition;
        boolean present = files.templates.matchVariants().exists(definition.worldTemplateId(), encodedRevision(ArtifactKind.MATCH_TEMPLATE));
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

    public CompletableFuture<Void> requestRelease() {
        CompletableFuture<Void> receipt;
        synchronized (files) {
            if (!closed) {
                closed = true;
                releasePending = --files.users == 0;
            }
            if (!releasePending) return CompletableFuture.completedFuture(null);
            if (releaseReceipt != null) return releaseReceipt.copy();
            receipt = new CompletableFuture<>();
            releaseReceipt = receipt;
        }

        try {
            files.release.get().whenComplete((ignored, failure) -> settleRelease(receipt, failure));
        } catch (RuntimeException failure) {
            settleRelease(receipt, failure);
        } catch (Error failure) {
            settleRelease(receipt, failure);
            throw failure;
        }
        return receipt.copy();
    }

    private void settleRelease(CompletableFuture<Void> receipt, Throwable failure) {
        synchronized (files) {
            if (failure == null) releasePending = false;
            releaseReceipt = null;
        }
        if (failure == null) receipt.complete(null);
        else receipt.completeExceptionally(failure);
    }

    @Override public void close() {
        var release = requestRelease();
        try {
            ResourceCleanup.awaitIoRelease(release);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not release the match source", failure);
        }
    }
}
