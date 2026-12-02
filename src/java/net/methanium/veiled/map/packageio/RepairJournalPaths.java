package net.methanium.veiled.map.packageio;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;

// Local repair-journal path grammar; never used to normalize imported package content.
final class RepairJournalPaths {
    static final int CURRENT_SCHEMA = 2;
    // Schema one wrote the staging path with the host's native separator.
    private static final Pattern LEGACY_STAGING = Pattern.compile("(\\.install-[A-Za-z0-9_-]+)[/\\\\]payload");

    private RepairJournalPaths() {}

    static String canonicalStaging(String path) throws IOException {
        try {
            PackagePaths.requireCanonical(path);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Unsafe repair staging", invalid);
        }
        if (!path.matches("\\.install-[A-Za-z0-9_-]+/payload")) throw new IOException("Unsafe repair staging");
        return path;
    }

    static String readStaging(int schema, String raw) throws IOException {
        if (schema == CURRENT_SCHEMA) return canonicalStaging(raw);
        if (schema != 1 || raw == null) throw new IOException("Unsupported repair journal");
        var match = LEGACY_STAGING.matcher(raw);
        if (!match.matches()) throw new IOException("Unsafe legacy staging");
        return canonicalStaging(match.group(1) + "/payload");
    }

    static String quarantine(String path, String digest) throws IOException {
        try {
            PackagePaths.requireHash(digest);
            PackagePaths.requireCanonical(path);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Unsafe repair quarantine", invalid);
        }
        String prefix = ".repair-" + digest + "-";
        if (!path.startsWith(prefix)) throw new IOException("Unsafe repair quarantine");
        String suffix = path.substring(prefix.length());
        try {
            if (!UUID.fromString(suffix).toString().equals(suffix)) throw new IOException("Noncanonical repair quarantine");
        } catch (IllegalArgumentException malformed) {
            throw new IOException("Invalid repair quarantine", malformed);
        }
        return path;
    }
}
