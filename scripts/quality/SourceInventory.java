package quality;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

public final class SourceInventory {
    public record Source(String path, String scope, JavaLines.Result lines) {}
    public record Directory(String path, int files, int folders) {
        public int entries() { return files + folders; }
    }
    public record Snapshot(List<Source> files, List<Directory> folders) {}
    private SourceInventory() {}
    public static Snapshot read(Path root, JavaLines lexer, Set<String> exclusions) throws IOException {
        List<Path> javaFiles = new ArrayList<>();
        List<Directory> directories = new ArrayList<>();
        walk(root, root, javaFiles, directories, exclusions);
        javaFiles.sort(Comparator.comparing(p -> relative(root, p)));
        List<Source> sources = new ArrayList<>();
        for (Path file : javaFiles) {
            String relative = relative(root, file);
            sources.add(new Source(relative, scope(relative), lexer.read(Files.readString(file, StandardCharsets.UTF_8))));
        }
        directories.sort(Comparator.comparing(Directory::path));
        return new Snapshot(List.copyOf(sources), List.copyOf(directories));
    }
    private static void walk(Path root, Path directory, List<Path> javaFiles, List<Directory> dirs,
            Set<String> exclusions) throws IOException {
        List<Path> children;
        try (var stream = Files.list(directory)) {
            children = stream.filter(p -> !exclusions.contains(relative(root, p))).sorted().toList();
        }
        int files = 0, folders = 0;
        for (Path child : children) {
            if (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                folders++;
                walk(root, child, javaFiles, dirs, exclusions);
            } else if (Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS)) {
                files++;
                if (child.toString().endsWith(".java")) javaFiles.add(child);
            } else {
                throw new IOException("Unsupported source entry: " + relative(root, child));
            }
        }
        String relative = relative(root, directory);
        if (!relative.isEmpty()) dirs.add(new Directory(relative, files, folders));
    }
    private static String scope(String path) {
        if (path.startsWith("scripts/")) return "tooling";
        if (path.startsWith("buildSrc/src/main/java/")) return "tooling";
        if (path.startsWith("buildSrc/src/test/java/")) return "test";
        if (path.startsWith("src/test/java/") || path.startsWith("src/gametest/java/")) return "test";
        if (path.startsWith("src/java/")) return "production";
        if (path.startsWith("engine/src/testFixtures/java/")) return "test";
        for (String module : List.of("shared-hosting", "relay-server", "telemetry", "engine")) {
            if (path.startsWith(module + "/src/main/java/")) return "production";
            if (path.startsWith(module + "/src/test/java/")) return "test";
        }
        throw new IllegalArgumentException("Classify the new Java source root explicitly: " + path);
    }
    private static String relative(Path root, Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }
}
