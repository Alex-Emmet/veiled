package net.methanium.veiled.map.packageio;

import net.methanium.veiled.hosting.catalogue.archive.PackageArchive;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.hosting.catalogue.archive.PackageWorkPhase;
import net.methanium.veiled.hosting.catalogue.archive.StorageBudget;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

/** Blocking installation work. Call from a bounded content worker, never a Minecraft thread. */
public final class MapPackageInstaller implements AutoCloseable {
    private static final Duration DOWNLOAD_STALL = Duration.ofMillis(
        Math.max(1, Long.getLong("veiled.package.downloadStallMillis", Duration.ofMinutes(10).toMillis())));
    private final URI origin;
    private final Path packages;
    private final InstalledPackageRegistry registry;
    private final HttpClient http;
    private final net.methanium.veiled.hosting.catalogue.PublishedCatalogue catalogue;
    private final PackageLimits limits = PackageLimits.deployment();

    public MapPackageInstaller(URI origin, Path packages, InstalledPackageRegistry registry) {
        if (!("http".equals(origin.getScheme()) || "https".equals(origin.getScheme())) || origin.getHost() == null || origin.getUserInfo() != null
                || origin.getQuery() != null || origin.getFragment() != null || !"/".equals(origin.getPath())) {
            throw new IllegalArgumentException("A configured HTTP or HTTPS service origin is required");
        }
        this.origin = origin;
        this.packages = packages;
        this.registry = registry;
        catalogue = new net.methanium.veiled.hosting.catalogue.PublishedCatalogue(origin);
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    public InstalledMapSelection install(MapRelease release, MapCompatibility expected, BooleanSupplier cancelled,
            LongConsumer progress) throws IOException, InterruptedException {
        return install(release,expected,cancelled,progress,ignored -> {});
    }
    public InstalledMapSelection install(MapRelease release,MapCompatibility expected,BooleanSupplier cancelled,
            LongConsumer progress,java.util.function.Consumer<PackageWorkPhase> phase) throws IOException,InterruptedException {
        try(var prepared=prepare(release,expected,cancelled,progress,phase)) {
            if(cancelled.getAsBoolean())throw new java.util.concurrent.CancellationException();
            phase.accept(PackageWorkPhase.PROMOTING_CACHE);registry.commit(prepared,release,expected);return release.selection();
        }
    }
    public PreparedPackage prepare(MapRelease release,MapCompatibility expected,BooleanSupplier cancelled,
            LongConsumer progress,java.util.function.Consumer<PackageWorkPhase> phase) throws IOException,InterruptedException {
        if (!release.compatibility().canLoadOn(expected)) throw new IncompatibleReleaseException();
        Files.createDirectories(packages);
        try (var cancellation=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("Veiled-Install-Cancellation").factory());
                var guard=PackageSourceLocks.exclusive(packages.resolve(".install.lock"))) {
            cancellation.scheduleAtFixedRate(() -> {if(cancelled.getAsBoolean())close();},0,100,java.util.concurrent.TimeUnit.MILLISECONDS);
            if(cancelled.getAsBoolean())throw new java.util.concurrent.CancellationException();
            registry.reconcileRepairs();
            reconcileStaging(packages);
            try {return prepareLocked(release,expected,cancelled,progress,phase);}
            catch(IOException failure) {
                if(cancelled.getAsBoolean())throw new java.util.concurrent.CancellationException();
                throw failure;
            }
        }
    }
    private PreparedPackage prepareLocked(MapRelease release,MapCompatibility expected,BooleanSupplier cancelled,
            LongConsumer progress,java.util.function.Consumer<PackageWorkPhase> phase) throws IOException,InterruptedException {
        catalogue.authenticate(release);
        var family=catalogue.family(release);
        var indexed=family.releases().stream().filter(v -> v.release().equals(release)).findFirst().orElseThrow();
        if (release.archiveBytes() > limits.maximumArchiveBytes()
                || indexed.expandedBytes() > limits.maximumExpandedBytes()) {
            throw new IOException("Package size exceeds deployment limit");
        }
        try (var scratch = PackageScratch.reserve(packages,
                StorageBudget.requiredBeforeDownload(release.archiveBytes(), indexed.expandedBytes(), 0))) {
            return stage(release, expected, cancelled, progress, phase, family, indexed.expandedBytes(), scratch);
        }
    }

    private PreparedPackage stage(MapRelease release, MapCompatibility expected, BooleanSupplier cancelled, LongConsumer progress,
            java.util.function.Consumer<PackageWorkPhase> phase,
            net.methanium.veiled.hosting.catalogue.release.MapFamily family, long expansion, PackageScratch scratch)
            throws IOException, InterruptedException {
        Path work = Files.createTempDirectory(packages, ".install-");
        PreparedPackage prepared;
        try {
            prepared = new PreparedPackage(work, release, PackageSourceLocks.exclusive(PreparedPackage.lockPath(work)));
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(() -> FileTreeOps.deleteTree(work), failure);
            throw failure;
        }
        try {
            Path archive = work.resolve("download.part");
            Path staging = Files.createDirectory(work.resolve("payload"));
            URI uri = origin.resolve("v1/map-packages/" + release.selection().archiveSha256());
            var request = HttpRequest.newBuilder(uri).timeout(DOWNLOAD_STALL).GET().build();
            phase.accept(PackageWorkPhase.DOWNLOADING);
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var input = response.body(); var output = scratch.open(archive, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                    var guard = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
                        Thread.ofPlatform().daemon().name("Veiled-Download-Cancellation").factory())) {
                record ReadWindow(long started) {}
                var waitingForRead = new java.util.concurrent.atomic.AtomicReference<ReadWindow>();
                var timedOut = new java.util.concurrent.atomic.AtomicBoolean();
                guard.scheduleAtFixedRate(() -> {
                    var window = waitingForRead.get();
                    boolean expired = window != null && System.nanoTime() - window.started() >= DOWNLOAD_STALL.toNanos()
                        && waitingForRead.compareAndSet(window, null);
                    if (expired) timedOut.set(true);
                    if (expired || cancelled.getAsBoolean()) {
                        try { input.close(); }
                        catch (IOException closing) { /* The reader reports the download failure. */ }
                    }
                }, 0, 100, java.util.concurrent.TimeUnit.MILLISECONDS);
                try {
                    if (response.statusCode() != 200) throw new IOException("Map download failed, HTTP " + response.statusCode());
                    long declared = response.headers().firstValueAsLong("Content-Length").orElse(-1);
                    if (declared != release.archiveBytes()) throw new IOException("Download size mismatch");
                    byte[] buffer = new byte[64 * 1024];
                    long received = 0;
                    while (true) {
                        if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Download cancelled");
                        var window = new ReadWindow(System.nanoTime());
                        waitingForRead.set(window);
                        int read = input.read(buffer);
                        if (!waitingForRead.compareAndSet(window, null)) throw new IOException("Map download stalled");
                        if (read == -1) break;
                        if (read > release.archiveBytes() - received) throw new IOException("Download exceeds release size");
                        output.write(buffer, 0, read);
                        received += read;
                        progress.accept(received);
                    }
                    if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Download cancelled");
                    if (received != release.archiveBytes()) throw new IOException("Truncated map download");
                } catch (IOException failure) {
                    if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Download cancelled");
                    if (timedOut.get()) throw new IOException("Map download stalled", failure);
                    throw failure;
                } finally {
                    waitingForRead.set(null);
                    guard.shutdownNow();
                }
            }
            if (PackageArchive.expandedBytes(archive, limits, cancelled) != expansion)
                throw new IOException("Indexed expansion size differs from authenticated archive plan");
            PackageArchive.extract(archive, staging, release, limits, cancelled, phase, scratch);
            if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Installation cancelled");
            phase.accept(PackageWorkPhase.VALIDATING_CONTENT);
            registry.validateStaging(prepared, expected, limits, new IoCancellation(cancelled));
            registry.rememberProvenance(family,release);
            return prepared;
        } catch (IOException | InterruptedException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(prepared, failure);
            throw failure;
        }
    }

    /** The installation lock is held and every repair journal has reconciled before this runs. */
    static void reconcileStaging(Path packages) throws IOException {
        try(var paths=Files.list(packages)) {
            for(var work:paths.filter(path -> path.getFileName().toString().matches("\\.install-[a-zA-Z0-9_-]+")).limit(64).toList()) {
                if(Files.isSymbolicLink(work))throw new IOException("Symlink in installation staging");
                try(var ownership=PackageSourceLocks.exclusive(PreparedPackage.lockPath(work))) {
                    FileTreeOps.deleteTree(work);
                } catch(PackageInUseException active) {continue;}
                Files.deleteIfExists(PreparedPackage.lockPath(work));
            }
        }
    }

    @Override public void close() { catalogue.close(); http.shutdownNow(); }
    public static final class IncompatibleReleaseException extends IOException {
        public IncompatibleReleaseException(){super("Incompatible release");}
    }
}
