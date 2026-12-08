package net.methanium.veiled.client.hosting;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;

// Drives InstalledPackageRegistry.reconcileRepairs against copies of a real installed package.
final class InstalledPackageRepairChecks {
    private static final String STAGING = ".install-repair";
    private final MapRelease release;
    private final String digest;
    private final Path installed;
    private Path packages;

    InstalledPackageRepairChecks(MapRelease release) {
        this.release = release;
        digest = release.selection().archiveSha256();
        installed = PrivateHosting.packageRoot().resolve(digest);
    }

    void run() throws IOException {
        Path scratch = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest");
        Files.createDirectories(scratch);
        String quarantine = ".repair-" + digest + "-" + java.util.UUID.randomUUID();
        try {
            // Schema-one journals written on Windows recover through the same canonical staging path.
            fresh(scratch);
            Path staged = copy(STAGING + "/payload");
            journal(1, STAGING + "\\payload", quarantine);
            recover("staging present");
            check(!Files.exists(staged.getParent()) && !Files.exists(packages.resolve(quarantine)), "Staging was not cleaned up");

            fresh(scratch);
            copy(digest);
            journal(2, STAGING + "/payload", quarantine);
            recover("target already promoted");

            fresh(scratch);
            copy(STAGING + "/payload");
            copy(quarantine);
            journal(2, STAGING + "/payload", quarantine);
            recover("old target already quarantined");
            check(!Files.exists(packages.resolve(quarantine)), "Quarantine was not deleted after promotion");

            fresh(scratch);
            copy(STAGING + "/payload");
            copy(digest);
            copy(quarantine);
            Path journal = journal(2, STAGING + "/payload", quarantine);
            reject("conflicting quarantine", journal, STAGING + "/payload", digest, quarantine);

            fresh(scratch);
            Path outside = packages.resolveSibling("outside");
            FileTreeOps.copyTree(installed, outside.resolve("payload"), () -> false);
            Files.createSymbolicLink(packages.resolve(STAGING), outside);
            journal = journal(2, STAGING + "/payload", quarantine);
            reject("symlinked staging", journal, digest + "-absent", "outside/payload");

            fresh(scratch);
            staged = copy(STAGING + "/payload");
            try (var files = Files.walk(staged)) {
                Path file = files.filter(Files::isRegularFile).findFirst().orElseThrow();
                Files.writeString(file, "tampered", java.nio.file.StandardOpenOption.APPEND);
            }
            journal = journal(1, STAGING + "\\payload", quarantine);
            reject("hash mismatch", journal, STAGING + "/payload");
        } finally {
            if (packages != null) FileTreeOps.deleteTree(packages.getParent());
        }
    }

    private void fresh(Path scratch) throws IOException {
        if (packages != null) FileTreeOps.deleteTree(packages.getParent());
        packages = Files.createDirectories(Files.createTempDirectory(scratch, "repair-").resolve("packages"));
    }

    private Path copy(String portable) throws IOException {
        Path target = net.methanium.veiled.hosting.catalogue.archive.PackagePaths.resolve(packages, portable);
        FileTreeOps.copyTree(installed, target, () -> false);
        return target;
    }

    private Path journal(long schema, String staging, String quarantine) throws IOException {
        var object = new com.google.gson.JsonObject();
        object.addProperty("schema", schema);
        object.add("release", StrictJson.GSON.toJsonTree(release));
        object.addProperty("staging", staging);
        object.addProperty("quarantine", quarantine);
        Path receipts = Files.createDirectories(packages.resolveSibling("packages-receipts"));
        return Files.writeString(receipts.resolve(digest + ".repair.json"), StrictJson.GSON.toJson(object));
    }

    private void recover(String scenario) throws IOException {
        var registry = new InstalledPackageRegistry(packages);
        registry.reconcileRepairs();
        Path receipts = packages.resolveSibling("packages-receipts");
        check(!Files.exists(receipts.resolve(digest + ".repair.json")), scenario + ": journal was retained after success");
        check(VersionedCatalogueJson.decodeRelease(StrictJson.read(receipts.resolve(digest + ".json"), 128 * 1024)).equals(release),
            scenario + ": receipt does not match the release");
        try (var source = registry.acquire(release.selection(), HostCompatibility.current(release.compatibility().requiredStemIds()))) {
            check(source.root().equals(packages.resolve(digest).toAbsolutePath().normalize()), scenario + ": repaired source differs");
        }
    }

    private void reject(String scenario, Path journal, String... retained) throws IOException {
        String bytes = Files.readString(journal);
        try {
            new InstalledPackageRegistry(packages).reconcileRepairs();
            throw new AssertionError(scenario + ": recovery accepted an unsafe repair");
        } catch (IOException expected) {
            // Recovery must fail closed and keep its inputs for retry.
        }
        check(Files.readString(journal).equals(bytes), scenario + ": rejected journal was rewritten");
        check(!Files.exists(packages.resolveSibling("packages-receipts").resolve(digest + ".json")), scenario + ": receipt was written");
        for (String portable : retained) {
            if (portable.endsWith("-absent")) {
                check(!Files.exists(packages.resolve(portable.substring(0, portable.length() - 7))), scenario + ": target was promoted");
            } else {
                Path path = portable.startsWith("outside") ? packages.resolveSibling(portable) : packages.resolve(portable);
                check(Files.isDirectory(path), scenario + ": recoverable data was removed at " + portable);
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
