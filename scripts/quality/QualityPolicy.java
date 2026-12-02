package quality;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class QualityPolicy {
    private record Limit(int ceiling, String reason) {}
    private QualityPolicy() {}

    static List<String> check(SourceInventory.Snapshot snapshot, List<DuplicateScan.Result> scans,
                              Path baseline, boolean strictSizes) throws IOException {
        Map<String, Integer> measured = measured(snapshot, scans);
        Map<String, Limit> limits = baseline == null ? Map.of() : read(baseline);
        List<String> errors = new ArrayList<>();
        for (var file : snapshot.files()) {
            String key = "file\t" + file.path();
            int size = file.lines().codeLines();
            if (size > 600 && (strictSizes || !limits.containsKey(key))) errors.add("Must split file: " + file.path() + " = " + size);
        }
        for (var folder : snapshot.folders()) {
            String key = "folder\t" + folder.path();
            if (folder.entries() > 40 && (strictSizes || !limits.containsKey(key))) errors.add("Must split folder: " + folder.path() + " = " + folder.entries());
        }
        if (baseline != null) {
            for (var current : measured.entrySet()) {
                Limit limit = limits.get(current.getKey());
                if (current.getKey().startsWith("clone\t") && limit == null) {
                    errors.add("Review new repeated block: " + current.getKey() + " occurrences=" + current.getValue());
                } else if (limit != null && current.getValue() > limit.ceiling()) {
                    errors.add("Baseline growth: " + current.getKey() + " " + limit.ceiling() + " -> " + current.getValue());
                }
            }
            for (var previous : limits.entrySet()) {
                Integer current = measured.get(previous.getKey());
                boolean resolvedSize = current != null && (previous.getKey().startsWith("file\t") && current <= 500
                    || previous.getKey().startsWith("folder\t") && current <= 20);
                if (current == null || resolvedSize || current < previous.getValue().ceiling()) {
                    errors.add("Prune or lower resolved baseline: " + previous.getKey());
                }
            }
        }
        return List.copyOf(errors);
    }

    static void writeBaseline(Path destination, SourceInventory.Snapshot snapshot,
                              List<DuplicateScan.Result> scans) throws IOException {
        List<String> rows = new ArrayList<>();
        rows.add("# kind\tpath-or-content-fingerprint\tmeasured-ceiling\treason");
        for (var file : snapshot.files()) if (file.lines().codeLines() > 500) {
            rows.add("file\t" + file.path() + "\t" + file.lines().codeLines() + "\tExisting size debt; track the named file split in the refactoring plan");
        }
        for (var folder : snapshot.folders()) if (folder.entries() > 20) {
            rows.add("folder\t" + folder.path() + "\t" + folder.entries() + "\tExisting layout debt; track the named folder split in the refactoring plan");
        }
        for (var scan : scans) if (scan.scope().equals("all-java")) for (var group : scan.groups()) {
            rows.add("clone\t" + group.fingerprint() + "\t" + group.occurrences().size()
                + "\tInitial exact repetition; inspect occurrence locations and record the retained contract or extraction work item");
        }
        Path parent = destination.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Files.writeString(destination, String.join("\n", rows) + "\n", StandardCharsets.UTF_8);
    }

    private static Map<String, Integer> measured(SourceInventory.Snapshot snapshot, List<DuplicateScan.Result> scans) {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (var file : snapshot.files()) result.put("file\t" + file.path(), file.lines().codeLines());
        for (var folder : snapshot.folders()) result.put("folder\t" + folder.path(), folder.entries());
        for (var scan : scans) if (scan.scope().equals("all-java")) for (var group : scan.groups()) {
            result.put("clone\t" + group.fingerprint(), group.occurrences().size());
        }
        return result;
    }
    private static Map<String, Limit> read(Path file) throws IOException {
        Map<String, Limit> result = new LinkedHashMap<>();
        for (String row : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (row.isBlank() || row.startsWith("#")) continue;
            String[] fields = row.split("\t", 4);
            if (fields.length != 4 || fields[1].isBlank() || fields[3].isBlank()
                    || !List.of("file", "folder", "clone").contains(fields[0])) throw new IOException("Invalid quality baseline row");
            int ceiling = Integer.parseInt(fields[2]);
            if (ceiling < 0) throw new IOException("Negative baseline ceiling");
            if (result.putIfAbsent(fields[0] + "\t" + fields[1], new Limit(ceiling, fields[3])) != null) {
                throw new IOException("Duplicate baseline key: " + fields[0] + " " + fields[1]);
            }
        }
        return result;
    }
}
