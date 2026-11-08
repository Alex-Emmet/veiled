package net.methanium.veiled.map.packageio;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.world.FileTreeOps;

/** Blocking installation work. Call from a bounded content worker, never a Minecraft thread. */
public final class MapPackageInstaller implements AutoCloseable {
    private final URI origin;
    private final Path packages;
    private final InstalledPackageRegistry registry;
    private final HttpClient http;

    public MapPackageInstaller(URI origin, Path packages, InstalledPackageRegistry registry) {
        if (!("http".equals(origin.getScheme()) || "https".equals(origin.getScheme())) || origin.getHost() == null || origin.getUserInfo() != null
                || origin.getQuery() != null || origin.getFragment() != null || !"/".equals(origin.getPath())) {
            throw new IllegalArgumentException("A configured HTTP or HTTPS service origin is required");
        }
        this.origin = origin;
        this.packages = packages;
        this.registry = registry;
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    public InstalledMapSelection install(MapRelease release, MapCompatibility expected, BooleanSupplier cancelled,
            LongConsumer progress) throws IOException, InterruptedException {
        return install(release,expected,cancelled,progress,ignored -> {});
    }
    public InstalledMapSelection install(MapRelease release,MapCompatibility expected,BooleanSupplier cancelled,
            LongConsumer progress,java.util.function.Consumer<PackageWorkPhase> phase) throws IOException,InterruptedException {
        if (!release.compatibility().equals(expected)) throw new IOException("Incompatible release");
        Files.createDirectories(packages);
        try (var guard=PackageSourceLocks.exclusive(packages.resolve(".install.lock"))) {
            try (var children=Files.list(packages)) {
                for (Path abandoned : children.filter(path -> path.getFileName().toString().startsWith(".install-")).toList()) FileTreeOps.deleteTree(abandoned);
            }
            return installLocked(release,expected,cancelled,progress,phase);
        }
    }
    private InstalledMapSelection installLocked(MapRelease release,MapCompatibility expected,BooleanSupplier cancelled,
            LongConsumer progress,java.util.function.Consumer<PackageWorkPhase> phase) throws IOException,InterruptedException {
        if (Files.getFileStore(packages).getUsableSpace() < release.archiveBytes()) throw new IOException("Insufficient disk space");
        Path work = Files.createTempDirectory(packages, ".install-");
        try {
            Path archive = work.resolve("download.part");
            Path staging = Files.createDirectory(work.resolve("payload"));
            URI uri = origin.resolve("v1/map-packages/" + release.selection().archiveSha256());
            var request = HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(10)).GET().build();
            phase.accept(PackageWorkPhase.DOWNLOADING);
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var input = response.body(); var output = Files.newOutputStream(archive);
                    var guard = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
                        Thread.ofPlatform().daemon().name("Veiled-Download-Cancellation").factory())) {
                long started = System.nanoTime();
                var timedOut = new java.util.concurrent.atomic.AtomicBoolean();
                guard.scheduleAtFixedRate(() -> {
                    boolean expired = System.nanoTime() - started >= Duration.ofMinutes(10).toNanos();
                    if (expired || cancelled.getAsBoolean()) {
                        timedOut.set(expired);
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
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Download cancelled");
                        if (read > release.archiveBytes() - received) throw new IOException("Download exceeds release size");
                        output.write(buffer, 0, read);
                        received += read;
                        progress.accept(received);
                    }
                    if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Download cancelled");
                    if (timedOut.get()) throw new IOException("Map download timed out");
                    if (received != release.archiveBytes()) throw new IOException("Truncated map download");
                } catch (IOException failure) {
                    if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Download cancelled");
                    throw failure;
                } finally { guard.shutdownNow(); }
            }
            PackageArchive.extract(archive, staging, release, PackageLimits.DEFAULT, cancelled,phase);
            if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Installation cancelled");
            phase.accept(PackageWorkPhase.PROMOTING_CACHE);
            registry.commit(staging, release, expected);
            return release.selection();
        } finally {
            FileTreeOps.deleteTree(work);
        }
    }

    @Override public void close() { http.shutdownNow(); }
}
