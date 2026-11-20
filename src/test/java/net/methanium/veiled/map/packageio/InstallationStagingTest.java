package net.methanium.veiled.map.packageio;

import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.hosting.catalogue.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InstallationStagingTest {
    @TempDir Path directory;

    @Test void repairJournalResolvesOnlyTheOwnedPayloadPath() throws Exception {
        Path target = directory.resolve(".install-prepared").resolve("payload");
        assertEquals(".install-prepared/payload", net.methanium.veiled.hosting.catalogue.archive.PackagePaths.relative(directory, target));
        assertEquals(target, InstalledPackageRegistry.resolveRepairStaging(directory, ".install-prepared/payload"));
        assertEquals(target, InstalledPackageRegistry.resolveRepairStaging(directory, ".install-prepared\\payload"));
        assertThrows(java.io.IOException.class, () -> InstalledPackageRegistry.resolveRepairStaging(directory, "../.install-prepared/payload"));
        assertThrows(java.io.IOException.class, () -> InstalledPackageRegistry.resolveRepairStaging(directory, ".install-prepared\\..\\payload"));
    }

    @Test void reconciliationDeletesAbandonedWorkButPreservesLivePreparedPackages() throws Exception {
        var packages=Files.createDirectory(directory.resolve("packages"));
        var active=Files.createDirectory(packages.resolve(".install-active"));
        var stale=Files.createDirectory(packages.resolve(".install-abandoned"));
        Files.writeString(stale.resolve("download.part"),"partial archive");
        var unrelated=Files.createDirectory(packages.resolve("user-content"));
        try(var install=PackageSourceLocks.exclusive(packages.resolve(".install.lock"));
                var owner=PackageSourceLocks.exclusive(PreparedPackage.lockPath(active))) {
            MapPackageInstaller.reconcileStaging(packages);
            assertTrue(Files.isDirectory(active));
            assertFalse(Files.exists(stale));
            assertTrue(Files.isDirectory(unrelated));
        }
        try(var install=PackageSourceLocks.exclusive(packages.resolve(".install.lock"))) {
            MapPackageInstaller.reconcileStaging(packages);
            assertFalse(Files.exists(active));
            assertTrue(Files.isDirectory(unrelated));
        }
    }
    @Test void cancellationClosesAuthenticationWaitingForResponseHeaders() throws Exception {
        var entered=new CountDownLatch(1);var releaseResponse=new CountDownLatch(1);
        var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange -> {
            entered.countDown();
            try {releaseResponse.await(10,TimeUnit.SECONDS);}
            catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
            finally {exchange.close();}
        });
        server.start();
        var cancelled=new AtomicBoolean();
        var compatibility=new MapCompatibility("26.3",8,10,3,"player-v5","build","registries",List.of("minecraft:overworld"));
        var release=new MapRelease("a".repeat(64),"Map","",4,new InstalledMapSelection("a".repeat(64),"map",1,"world",1),100,compatibility,null);
        var packages=directory.resolve("packages");
        try(var worker=Executors.newSingleThreadExecutor();var installer=new MapPackageInstaller(
                java.net.URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/"),packages,new InstalledPackageRegistry(packages))) {
            var result=worker.submit(() -> installer.prepare(release,compatibility,cancelled::get,ignored -> {},ignored -> {}));
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            cancelled.set(true);
            var failure=assertThrows(ExecutionException.class,() -> result.get(2,TimeUnit.SECONDS));
            assertInstanceOf(CancellationException.class,failure.getCause());
        } finally {releaseResponse.countDown();server.stop(0);}
    }
}
