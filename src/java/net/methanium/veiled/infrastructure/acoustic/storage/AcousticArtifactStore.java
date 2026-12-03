package net.methanium.veiled.infrastructure.acoustic.storage;

import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticBounds;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCodec;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyPage;
import net.methanium.veiled.infrastructure.acoustic.geometry.PagedAcousticFile;
import net.methanium.veiled.infrastructure.acoustic.geometry.PagedAcousticTopologyCompiler;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.infrastructure.acoustic.geometry.InvalidAcousticArtifactException;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.world.storage.ArtifactPaths;
import net.methanium.veiled.infrastructure.world.storage.CancellationInputStream;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.publication.PublicationProducts.ProductRef;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.Blob;
import net.methanium.veiled.map.publication.PublicationRepository.Compatibility;
import net.methanium.veiled.map.publication.PublicationRepository.Digest;
import net.methanium.veiled.map.publication.PublicationRepository.Receipt;
import net.methanium.veiled.map.publication.PublicationRepository.ValidatedArtifact;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.UUID;

public final class AcousticArtifactStore {
    private static final long MAX_ENCODED_BYTES = 512L * 1024 * 1024;
    private static final String MEDIA_KIND = "application/vnd.veiled.acoustic";
    private final Path root;
    private final boolean readOnly;
    private final NavigationArtifactStore navigation;

    public Path worldRoot() { return root.toAbsolutePath().normalize().getParent(); }
    public AcousticArtifactStore(Path root) { this(root, false); }
    private AcousticArtifactStore(Path root, boolean readOnly) {
        this.root = root;
        this.readOnly = readOnly;
        var navigationRoot = root.resolveSibling("navigation");
        navigation = readOnly ? NavigationArtifactStore.readOnly(navigationRoot) : new NavigationArtifactStore(navigationRoot);
    }
    public static AcousticArtifactStore readOnly(Path root) { return new AcousticArtifactStore(root, true); }
    private void requireWritable() {
        if (readOnly) throw new IllegalStateException("Installed acoustic sources are read-only");
    }
    public NavigationArtifactStore navigationArtifacts() { return navigation; }
    public Path recoveryDirectory(String recoveryId) {
        return ArtifactPaths.recoveryDirectory(root, recoveryId);
    }

    public boolean exists(String templateId, long revision) { return Files.isRegularFile(path(templateId, revision)); }
    public java.util.Set<Long> revisions(String templateId) {
        try { return ArtifactPaths.revisions(root, templateId); }
        catch (IOException failure) {
            throw new IllegalStateException("Could not enumerate acoustics for " + templateId, failure);
        }
    }
    public boolean hasRevisions(String templateId) { return !revisions(templateId).isEmpty(); }

    public AcousticTopology load(String templateId, long revision) {
        try {
            return load(templateId, revision, new IoCancellation());
        } catch (IOException failure) {
            throw new IllegalStateException("Could not load acoustics " + templateId + "@" + revision + ": " + failure.getMessage(), failure);
        }
    }

    public AcousticTopology load(String templateId, long revision, IoCancellation cancellation) throws IOException {
        Path path = path(templateId, revision);
        if (format(path) == AcousticTopologyCodec.FORMAT_VERSION) return read(path, cancellation, null);

        return openTopology(openValidatedPages(path, templateId, revision, scratchDirectory(), cancellation), null, cancellation::check);
    }

    public static AcousticTopology loadPublication(PublicationRepository.PublicationLease publication, ProductRef product,
            IoCancellation cancellation) throws IOException, SQLException {
        var receipt = product.receipt();
        if (product.kind() != ArtifactKind.ACOUSTIC
                || !receipt.equals(publication.checked().manifest().artifacts().get(ArtifactKind.ACOUSTIC))
                || !supportsPagedPublication(receipt)) {
            throw new IOException("Acoustic topology does not match the retained publication");
        }
        cancellation.check();
        Path staging = Files.createTempFile(scratchDirectory(), "veiled-publication-acoustics-", ".pages");
        try {
            var hash = PackageHashes.sha256Digest();
            try (var input = new DigestInputStream(publication.open(ArtifactKind.ACOUSTIC), hash);
                    var output = Files.newOutputStream(staging)) {
                FileTreeOps.copyBytes(input, output, new byte[64 * 1024], cancellation);
            }
            if (Files.size(staging) != receipt.blob().byteLength()
                    || !HexFormat.of().formatHex(hash.digest()).equals(receipt.blob().digest().hex())) {
                throw new IOException("Acoustic topology bytes do not match the retained publication");
            }
            var source = openValidatedPages(staging, product.encodedTemplateId(), product.encodedRevision(), scratchDirectory(), cancellation);
            return openTopology(source, staging, cancellation::check);
        } catch (IOException | SQLException | RuntimeException | Error failure) {
            try { Files.deleteIfExists(staging); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public static boolean supportsPagedPublication(Receipt receipt) {
        return receipt.compatibility().formatVersion() == PagedAcousticFile.FORMAT_VERSION && MEDIA_KIND.equals(receipt.blob().mediaKind());
    }

    public static int format(Path path) throws IOException {
        try (var input = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            input.mark(4096);
            if (PagedAcousticFile.hasHeader(input)) return PagedAcousticFile.FORMAT_VERSION;
            input.reset();
            if (AcousticTopologyCodec.hasHeader(input)) return AcousticTopologyCodec.FORMAT_VERSION;
            throw new InvalidAcousticArtifactException("Unsupported acoustic artifact format");
        }
    }

    private static Path scratchDirectory() {
        return Path.of(System.getProperty("java.io.tmpdir"));
    }

    private static AcousticTopology read(Path source, IoCancellation cancellation, MessageDigest digest) throws IOException {
        cancellation.check();
        if (Files.size(source) > MAX_ENCODED_BYTES)
            throw new InvalidAcousticArtifactException("Acoustic artifact exceeds maximum encoded size");
        try (var file = Files.newInputStream(source);
                var input = new CancellationInputStream(digest == null ? file : new DigestInputStream(file, digest), cancellation::check)) {
            return AcousticTopologyCodec.read(input, cancellation::check);
        }
    }

    public void save(String templateId, long revision, AcousticTopology topology) {
        var binding = new AcousticValidationReceipt.Binding(UUID.randomUUID(), templateId, revision, revision, "",
            topology.requiresNavigation(), topology.requiresMatchTemplate());
        try {
            publishValidated(binding, topology, new IoCancellation());
        } catch (IOException failure) {
            throw new IllegalStateException("Could not publish acoustics " + templateId + "@" + revision, failure);
        }
    }

    public AcousticValidationReceipt publishValidated(AcousticValidationReceipt.Binding binding,
            AcousticTopology topology, IoCancellation cancellation) throws IOException {
        requireWritable();
        Path target = path(binding.templateId(), binding.artifactRevision());
        Path staging = prepareStaging(binding, cancellation);
        boolean stagingOwned = false;
        try {
            if (topology.paged()) {
                Path compiled = topology.stagedAcoustics();
                if (compiled == null) throw new IllegalArgumentException("Missing staged acoustic compilation");
                Files.move(compiled, staging);
                stagingOwned = true;
                DurableFiles.forceDirectory(compiled.getParent());
                PagedAcousticFile.requireCapabilities(staging, topology.requiresNavigation(), topology.requiresMatchTemplate());
            } else {
                try (var file = Files.newOutputStream(staging, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    stagingOwned = true;
                    AcousticTopologyCodec.write(file, topology);
                }
            }
            var receipt = validate(staging, binding, cancellation);
            cancellation.check();
            DurableFiles.replace(staging, target);
            return receipt;
        } catch (IOException | RuntimeException failure) {
            if (stagingOwned) ResourceCleanup.closeAfterFailure(() -> discardStaging(binding), failure);
            throw failure;
        }
    }

    public Path stagePaged(AcousticValidationReceipt.Binding binding, PagedAcousticFile.Descriptor descriptor,
            Iterator<AcousticTopologyPage> pages, IoCancellation cancellation) throws IOException {
        requireWritable();
        if (!binding.templateId().equals(descriptor.templateId()) || binding.artifactRevision() != descriptor.revision()
                || binding.navigationRequired() && !descriptor.requiresNavigation()
                || binding.matchTemplateRequired() && !descriptor.requiresMatchTemplate())
            throw new InvalidAcousticArtifactException("Paged acoustics do not satisfy the publication binding");

        Path staging = prepareStaging(binding, cancellation);
        PagedAcousticFile.write(staging, descriptor, pages, cancellation::check);
        try (var source = openValidatedPages(staging, binding.templateId(), binding.artifactRevision(), staging.getParent(), cancellation)) {
            return staging;
        } catch (IOException | RuntimeException failure) {
            ResourceCleanup.closeAfterFailure(() -> discardStaging(binding), failure);
            throw failure;
        }
    }

    public Path stagePagedCompilation(AcousticValidationReceipt.Binding binding, MapDefinition map, AcousticBounds bounds,
            PagedAcousticTopologyCompiler.Sections sections, IoCancellation cancellation) throws IOException {
        requireWritable();
        if (!binding.templateId().equals(map.worldTemplateId()) || binding.mapRevision() != map.revision())
            throw new InvalidAcousticArtifactException("Paged acoustic input differs from its publication binding");

        Path staging = prepareStaging(binding, cancellation);
        var output = new PagedAcousticTopologyCompiler.Output(staging, staging.getParent(), binding.artifactRevision(),
            binding.navigationRequired(), binding.matchTemplateRequired());
        PagedAcousticTopologyCompiler.compile(map, bounds, sections, output, cancellation::check);
        return staging;
    }

    public AcousticTopology compilePaged(MapDefinition map, AcousticBounds bounds, PagedAcousticTopologyCompiler.Sections sections,
            Runnable checkpoint) throws IOException {
        requireWritable();
        Path scratch = root.resolve(".staging");
        DurableFiles.createDirectories(scratch);
        Path staging = scratch.resolve("acoustic-" + UUID.randomUUID() + ".bin");
        var output = new PagedAcousticTopologyCompiler.Output(staging, scratch, map.artifactRevision(), false, true);
        PagedAcousticTopologyCompiler.compile(map, bounds, sections, output, checkpoint);
        return openCompiled(map, staging, checkpoint);
    }

    public <T> java.util.concurrent.CompletableFuture<T> compilePagedAsync(MapDefinition map, AcousticBounds bounds,
            PagedAcousticTopologyCompiler.Sections sections,
            net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.PartitionWindow window,
            net.methanium.veiled.infrastructure.world.preparation.PreparationTrace trace, Runnable checkpoint,
            java.util.function.Function<AcousticTopology, T> adopt) {
        requireWritable();
        Path scratch = root.resolve(".staging");
        Path staging = scratch.resolve("acoustic-" + UUID.randomUUID() + ".bin");
        var output = new PagedAcousticTopologyCompiler.Output(staging, scratch, map.artifactRevision(), false, true);
        return PagedAcousticTopologyCompiler.compileAsync(map, bounds, sections, output, window, trace, checkpoint, descriptor -> {
            var topology = openCompiled(map, staging, checkpoint);
            try {
                return adopt.apply(topology);
            } catch (RuntimeException | Error failure) {
                ResourceCleanup.closeAfterFailure(topology, failure);
                throw failure;
            }
        });
    }

    private static AcousticTopology openCompiled(MapDefinition map, Path staging, Runnable checkpoint) throws IOException {
        try {
            var source = PagedAcousticFile.open(staging, map.worldTemplateId(), map.artifactRevision(), checkpoint);
            return openTopology(source, staging, checkpoint);
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(() -> Files.deleteIfExists(staging), failure);
            throw failure;
        }
    }

    private static AcousticTopology openTopology(PagedAcousticFile source, Path staging, Runnable checkpoint) {
        try {
            checkpoint.run();
            return new AcousticTopology(source, staging);
        } catch (RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(source, failure);
            throw failure;
        }
    }

    public PagedAcousticFile openPaged(String templateId, long revision, Path scratch, IoCancellation cancellation) throws IOException {
        return openValidatedPages(path(templateId, revision), templateId, revision, scratch, cancellation);
    }

    private static PagedAcousticFile openValidatedPages(Path path, String templateId, long revision, Path scratch,
            IoCancellation cancellation) throws IOException {
        var source = PagedAcousticFile.open(path, templateId, revision, cancellation::check);
        try {
            source.validateTopology(scratch, cancellation::check);
            cancellation.check();
            return source;
        } catch (IOException | RuntimeException failure) {
            ResourceCleanup.closeAfterFailure(source, failure);
            throw failure;
        }
    }

    private Path prepareStaging(AcousticValidationReceipt.Binding binding, IoCancellation cancellation) throws IOException {
        cancellation.check();
        Path staging = stagingPath(binding);
        Path published = path(binding.templateId(), binding.artifactRevision());
        if (Files.exists(published, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(published.toString());
        DurableFiles.createDirectories(staging.getParent());
        return staging;
    }

    public AcousticValidationReceipt validate(AcousticValidationReceipt.Binding binding, IoCancellation cancellation)
            throws IOException {
        return validate(path(binding.templateId(), binding.artifactRevision()), binding, cancellation);
    }

    public void installPublication(PublicationRepository repository, PublicationRepository.Intent intent, Path encoded,
            AcousticValidationReceipt.Binding binding, IoCancellation cancellation) throws IOException, SQLException {
        repository.install(intent, ArtifactKind.ACOUSTIC, encoded, publicationValidator(intent, binding, cancellation));
    }

    public void installPublication(PublicationRepository repository, PublicationRepository.Intent intent, AcousticTopology topology,
            AcousticValidationReceipt.Binding binding, IoCancellation cancellation) throws IOException, SQLException {
        repository.install(intent, ArtifactKind.ACOUSTIC, owned -> {
            cancellation.check();
            if (topology.paged()) {
                Path compiled = topology.stagedAcoustics();
                if (compiled == null) throw new IOException("Missing staged acoustic compilation");
                try (var input = new CancellationInputStream(Files.newInputStream(compiled, LinkOption.NOFOLLOW_LINKS), cancellation::check);
                        var output = Files.newOutputStream(owned)) {
                    input.transferTo(output);
                }
                PagedAcousticFile.requireCapabilities(owned, binding.navigationRequired() || topology.requiresNavigation(),
                    binding.matchTemplateRequired() || topology.requiresMatchTemplate());
            } else {
                var encoded = binding.navigationRequired() ? topology.requiringNavigation() : topology;
                if (binding.matchTemplateRequired()) encoded = encoded.requiringMatchTemplate();
                try (var output = Files.newOutputStream(owned)) {
                    AcousticTopologyCodec.write(output, encoded);
                }
            }
        }, publicationValidator(intent, binding, cancellation));
    }

    private static PublicationRepository.Validator publicationValidator(PublicationRepository.Intent intent,
            AcousticValidationReceipt.Binding binding, IoCancellation cancellation) {
        if (!intent.id().equals(binding.publicationId()) || intent.source().ordinal() != binding.mapRevision()
                || (intent.required().containsKey(ArtifactKind.NAVIGATION) != binding.navigationRequired())
                || (intent.required().containsKey(ArtifactKind.MATCH_TEMPLATE) != binding.matchTemplateRequired())) {
            throw new IllegalArgumentException("Acoustic binding differs from the captured publication");
        }
        return persisted -> {
            var validated = validate(persisted, binding, cancellation);
            validated.requireBinding(binding);
            var blob = new Blob(new Digest(validated.sha256()), validated.encodedBytes(), MEDIA_KIND);
            var result = PublicationReceiptBinding.digest(Boolean.toString(validated.requiresNavigation()),
                Boolean.toString(validated.requiresMatchTemplate()));
            return new ValidatedArtifact(blob, publicationCompatibility(validated.format(), binding), result);
        };
    }

    public static Compatibility publicationCompatibility(int format, AcousticValidationReceipt.Binding binding) {
        if (!PagedAcousticFile.supports(format)) throw new IllegalArgumentException("Unsupported acoustic artifact format");
        var dependencies = PublicationReceiptBinding.digest(binding.templateId(), Long.toString(binding.artifactRevision()),
            binding.inputDigest(), Boolean.toString(binding.navigationRequired()), Boolean.toString(binding.matchTemplateRequired()));
        return new Compatibility(format, AcousticTopologyCodec.SEMANTICS, dependencies, "veiled-acoustic-topology-v1");
    }

    public void verifyPublishedBytes(AcousticValidationReceipt receipt, IoCancellation cancellation) throws IOException {
        var binding = receipt.binding();
        Path source = path(binding.templateId(), binding.artifactRevision());
        if (Files.size(source) != receipt.encodedBytes())
            throw new InvalidAcousticArtifactException("Published acoustic artifact length changed");
        PackageHashes.Content content;
        try (var input = new CancellationInputStream(Files.newInputStream(source), cancellation::check)) {
            content = PackageHashes.inspect(input, cancellation::check);
        }
        if (content.byteLength() != receipt.encodedBytes() || !content.sha256().equals(receipt.sha256()))
            throw new InvalidAcousticArtifactException("Published acoustic artifact differs from the validation receipt");
    }

    private static AcousticValidationReceipt validate(Path source, AcousticValidationReceipt.Binding binding,
            IoCancellation cancellation) throws IOException {
        int format = format(source);
        if (format == PagedAcousticFile.FORMAT_VERSION) {
            try (var paged = openValidatedPages(source, binding.templateId(), binding.artifactRevision(), scratchDirectory(), cancellation)) {
                var descriptor = paged.descriptor();
                if (binding.navigationRequired() && !descriptor.requiresNavigation()
                        || binding.matchTemplateRequired() && !descriptor.requiresMatchTemplate())
                    throw new InvalidAcousticArtifactException("Acoustics do not satisfy the publication requirements");

                try (var input = new CancellationInputStream(Files.newInputStream(source), cancellation::check)) {
                    var content = PackageHashes.inspect(input, cancellation::check);
                    return new AcousticValidationReceipt(binding, format, PagedAcousticFile.SEMANTICS, content.byteLength(),
                        content.sha256(), descriptor.requiresNavigation(), descriptor.requiresMatchTemplate());
                }
            }
        }
        long length = Files.size(source);
        var digest = PackageHashes.sha256Digest();
        var topology = read(source, cancellation, digest);
        if (binding.navigationRequired() && !topology.requiresNavigation()
                || binding.matchTemplateRequired() && !topology.requiresMatchTemplate()) {
            throw new InvalidAcousticArtifactException("Acoustics do not satisfy the publication requirements");
        }
        return new AcousticValidationReceipt(binding, AcousticTopologyCodec.FORMAT_VERSION, AcousticTopologyCodec.SEMANTICS,
            length, HexFormat.of().formatHex(digest.digest()), topology.requiresNavigation(), topology.requiresMatchTemplate());
    }

    public void discardStaging(AcousticValidationReceipt.Binding binding) throws IOException {
        requireWritable();
        Path staging = stagingPath(binding);
        if (Files.deleteIfExists(staging)) DurableFiles.forceDirectory(staging.getParent());
    }

    private Path stagingPath(AcousticValidationReceipt.Binding binding) {
        Path target = path(binding.templateId(), binding.artifactRevision());
        return target.resolveSibling(target.getFileName() + "." + binding.publicationId() + ".tmp");
    }

    public void delete(String templateId, long revision) {
        requireWritable();
        try { Files.deleteIfExists(path(templateId, revision)); }
        catch (IOException failure) { throw new IllegalStateException("Could not delete acoustic artifact", failure); }
    }

    public void quarantine(String templateId, long revision, Path destination) {
        requireWritable();
        moveToRecovery(path(templateId, revision), destination);
    }

    private static void moveToRecovery(Path source, Path destination) {
        try {
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.quarantine(source, destination);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not quarantine acoustic artifact " + source, failure);
        }
    }

    public Path path(String templateId, long revision) {
        return ArtifactPaths.revision(root, templateId, revision);
    }
}
