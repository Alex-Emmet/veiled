package net.methanium.veiled.hosting.catalogue.archive;

import java.nio.file.Path;
import java.util.Locale;

public final class PackagePaths {
    private PackagePaths() {}

    public static String requireCanonical(String path) {
        if (path == null || path.isEmpty() || path.length() > 512 || path.startsWith("/") || path.indexOf('\\') >= 0) {
            throw new IllegalArgumentException("Invalid package path");
        }
        for (String part : path.split("/", -1)) {
            if (!part.matches("[A-Za-z0-9_.-]+") || part.equals(".") || part.equals("..")
                    || part.endsWith(".") || part.length() > 128
                    || part.toUpperCase(Locale.ROOT).matches("(CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9])(\\..*)?")) {
                throw new IllegalArgumentException("Nonportable package path");
            }
        }
        return path;
    }

    public static Path resolve(Path root, String path) {
        requireCanonical(path);
        Path result = root;
        for (String part : path.split("/")) result = result.resolve(part);
        return result;
    }

    public static String relative(Path root, Path file) {
        Path base = root.toAbsolutePath().normalize();
        Path target = file.toAbsolutePath().normalize();
        if (!target.startsWith(base) || target.equals(base)) throw new IllegalArgumentException("File outside package");
        var parts = new java.util.ArrayList<String>();
        for (Path part : base.relativize(target)) parts.add(part.toString());
        return requireCanonical(String.join("/", parts));
    }

    public static String requireHash(String hash) {
        if (hash == null || !hash.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid SHA-256 digest");
        return hash;
    }

    public static String requireId(String id) {
        if (id == null || !id.matches("[a-z0-9_-]{1,128}")) throw new IllegalArgumentException("Invalid content identity");
        return id;
    }
}
