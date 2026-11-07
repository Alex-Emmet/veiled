package net.methanium.veiled.hosting;

import java.nio.file.Path;
import java.util.Objects;

public record VeiledStoragePaths(Path profileRoot, Path editableMaps, Path editableWorlds, Path installedPackages,
        Path runtimeWorlds, Path transactions, Path auditLogs) {
    public VeiledStoragePaths {
        profileRoot = normalize(profileRoot);
        editableMaps = normalize(editableMaps);
        editableWorlds = normalize(editableWorlds);
        installedPackages = normalize(installedPackages);
        runtimeWorlds = normalize(runtimeWorlds);
        transactions = normalize(transactions);
        auditLogs = normalize(auditLogs);
        for (Path mutable : java.util.List.of(profileRoot, editableMaps, editableWorlds, runtimeWorlds, transactions, auditLogs)) {
            if (mutable.startsWith(installedPackages) || installedPackages.startsWith(mutable)) {
                throw new IllegalArgumentException("Package storage must be separate from mutable storage");
            }
        }
    }
    private static Path normalize(Path path) { return Objects.requireNonNull(path).toAbsolutePath().normalize(); }
}
