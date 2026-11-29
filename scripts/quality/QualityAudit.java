package quality;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class QualityAudit {
    private QualityAudit() {}

    public static void main(String[] arguments) throws Exception {
        Map<String, String> options = options(arguments);
        Path root = Path.of(options.getOrDefault("--root", ".")).toAbsolutePath().normalize();
        Path output = Path.of(options.getOrDefault("--out", "build/reports/quality")).toAbsolutePath().normalize();
        Path baseline = options.containsKey("--baseline") ? Path.of(options.get("--baseline")) : null;
        Path baselineOut = options.containsKey("--baseline-out") ? Path.of(options.get("--baseline-out")) : null;
        if (baseline != null && baselineOut != null) throw new IllegalArgumentException("Checking and replacing a baseline must be separate commands");
        JavaLines lexer = new JavaLines();
        Path exclusions = Path.of(options.getOrDefault("--exclusions", "gradle/quality-inventory-exclusions.txt"));
        var snapshot = SourceInventory.read(root, lexer, Set.copyOf(Files.readAllLines(exclusions)));
        Files.createDirectories(output);
        List<DuplicateScan.Result> scans = new ArrayList<>();
        for (String scope : List.of("production", "test", "tooling", "production-and-tests", "all-java")) {
            var files = snapshot.files().stream().filter(f -> switch (scope) {
                case "all-java" -> true;
                case "production-and-tests" -> !f.scope().equals("tooling");
                default -> f.scope().equals(scope);
            }).toList();
            scans.add(DuplicateScan.scan(scope, files, lexer));
        }
        List<Map<String, Object>> summaries = new ArrayList<>();
        for (var scan : scans) {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("scope", scan.scope());
            summary.put("files", scan.files().size());
            summary.put("eligibleCodeLines", scan.eligibleLines());
            summary.put("duplicatedCodeLines", scan.affectedLines());
            summary.put("duplicationRatio", scan.eligibleLines() == 0 ? 0 : (double) scan.affectedLines() / scan.eligibleLines());
            summary.put("distinctMaximalBlocks", scan.groups().size());
            summary.put("blockOccurrences", scan.occurrences());
            summary.put("copiesBeyondOnePerGroup", scan.occurrences() - scan.groups().size());
            summaries.add(summary);
            List<Object> groups = new ArrayList<>();
            for (var group : scan.groups()) {
                List<Object> occurrences = new ArrayList<>();
                for (var occurrence : group.occurrences()) occurrences.add(Map.of(
                    "path", occurrence.path(), "startLine", occurrence.firstLine(), "endLine", occurrence.lastLine(),
                    "codeLineNumbers", occurrence.physicalLines()));
                groups.add(Map.of("fingerprint", group.fingerprint(), "codeLines", group.lineIds().size(),
                    "occurrenceCount", group.occurrences().size(), "normalizedLines", group.lineIds().stream().map(lexer::tokens).toList(),
                    "occurrences", occurrences));
            }
            JsonOutput.write(output.resolve(scan.scope() + "-groups.json"), groups);
            List<Object> files = new ArrayList<>();
            for (int i = 0; i < scan.files().size(); i++) {
                var source = scan.files().get(i);
                var retained = source.lines().retained();
                List<Integer> physical = scan.coverage().get(i).stream().map(index -> retained.get(index).physical()).boxed().toList();
                files.add(Map.of("path", source.path(), "scope", source.scope(), "codeLines", source.lines().codeLines(),
                    "eligibleCodeLines", retained.size(), "duplicatedCodeLines", physical.size(), "duplicatedPhysicalLines", physical));
            }
            JsonOutput.write(output.resolve(scan.scope() + "-files.json"), files);
        }
        var policy = Map.of(
            "fileShouldSplitAbove", 500, "fileMustSplitAbove", 600,
            "folderShouldSplitAbove", 20, "folderMustSplitAbove", 40);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("method", "Snapshot-compatible Java lexical audit: equal retained physical-line tokens; at least three lines; names and literals preserved");
        report.put("policy", policy);
        report.put("scans", summaries);
        report.put("filesShouldSplit", snapshot.files().stream().filter(f -> f.lines().codeLines() > 500 && f.lines().codeLines() <= 600).count());
        report.put("filesMustSplit", snapshot.files().stream().filter(f -> f.lines().codeLines() > 600).count());
        report.put("foldersShouldSplit", snapshot.folders().stream().filter(f -> f.entries() > 20 && f.entries() <= 40).count());
        report.put("foldersMustSplit", snapshot.folders().stream().filter(f -> f.entries() > 40).count());
        JsonOutput.write(output.resolve("summary.json"), report);
        var folders = snapshot.folders().stream().map(f -> Map.of(
            "path", f.path(), "directFiles", f.files(), "directFolders", f.folders(), "directEntries", f.entries())).toList();
        JsonOutput.write(output.resolve("folders.json"), folders);
        List<String> warnings = new ArrayList<>();
        for (var file : snapshot.files()) if (file.lines().codeLines() > 500) warnings.add("FILE\t" + file.path() + "\t" + file.lines().codeLines());
        for (var folder : snapshot.folders()) if (folder.entries() > 20) warnings.add("FOLDER\t" + folder.path() + "\t" + folder.entries());
        Files.writeString(output.resolve("size-findings.tsv"), String.join("\n", warnings) + "\n", StandardCharsets.UTF_8);
        if (baselineOut != null) QualityPolicy.writeBaseline(baselineOut, snapshot, scans);
        var errors = QualityPolicy.check(snapshot, scans, baseline, options.containsKey("--strict-sizes"));
        JsonOutput.write(output.resolve("policy-errors.json"), errors);
        for (var summary : summaries) System.out.println(JsonOutput.encode(summary));
        System.out.println("Size policy: " + report.get("filesMustSplit") + " mandatory files, " + report.get("filesShouldSplit")
            + " recommended files; " + report.get("foldersMustSplit") + " mandatory folders, " + report.get("foldersShouldSplit") + " recommended folders");
        System.out.println("Reports: " + output);
        if (!options.containsKey("--report-only") && !errors.isEmpty()) {
            errors.forEach(System.err::println);
            throw new IllegalStateException("Quality policy failed; see policy-errors.json");
        }
    }

    private static Map<String, String> options(String[] arguments) {
        Map<String, String> result = new LinkedHashMap<>();
        for (int i = 0; i < arguments.length; i++) {
            String key = arguments[i];
            if (List.of("--report-only", "--strict-sizes").contains(key)) result.put(key, "true");
            else if (List.of("--root", "--out", "--baseline", "--baseline-out", "--exclusions").contains(key) && i + 1 < arguments.length) {
                result.put(key, arguments[++i]);
            } else throw new IllegalArgumentException("Unknown or incomplete argument: " + key);
        }
        return result;
    }
}
