package quality;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class QualityAuditChecks {
    private static int checks;
    private static void require(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }
    private static SourceInventory.Source source(JavaLines lexer, String path, String text) {
        return new SourceInventory.Source(path, "production", lexer.read(text));
    }
    private static SourceInventory.Snapshot size(int lines, int entries) {
        return new SourceInventory.Snapshot(List.of(new SourceInventory.Source("src/java/Test.java", "production",
            new JavaLines.Result(lines, lines, List.of()))), List.of(new SourceInventory.Directory("large", entries, 0)));
    }
    public static void main(String[] args) throws Exception {
        Path temp = Path.of(args[0]);
        Files.createDirectories(temp);
        JavaLines lexer = new JavaLines();
        String three = "int total = 1;\nconsume(total);\nfinish();\n";
        var a = source(lexer, "src/java/A.java", three);
        var b = source(lexer, "src/java/B.java", "package p;\nimport q.R;\n{\nint total=1; // same\n\nconsume ( total ) ;\n}\nfinish ( );\n");
        var match = DuplicateScan.scan("all-java", List.of(a, b), lexer);
        require(match.groups().size() == 1 && match.occurrences() == 2 && match.affectedLines() == 6, "normalization");
        var changedName = source(lexer, "src/java/B.java", three.replace("total", "sum"));
        require(DuplicateScan.scan("all-java", List.of(a, changedName), lexer).groups().isEmpty(), "identifier changes");
        var literalA = source(lexer, "src/java/A.java", "use(\"a b\");\nnext();\nfinish();\n");
        var literalB = source(lexer, "src/java/B.java", "use(\"ab\");\nnext();\nfinish();\n");
        require(DuplicateScan.scan("all-java", List.of(literalA, literalB), lexer).groups().isEmpty(), "literal spaces");
        var overlap = source(lexer, "src/java/C.java", "tick();\ntick();\ntick();\ntick();\n");
        var overlapResult = DuplicateScan.scan("all-java", List.of(overlap), lexer);
        require(overlapResult.groups().size() == 1 && overlapResult.occurrences() == 2 && overlapResult.affectedLines() == 4, "overlapping starts");
        require(QualityPolicy.check(size(600, 40), List.of(), null, false).isEmpty(), "strict threshold boundary");
        require(QualityPolicy.check(size(601, 41), List.of(), null, false).size() == 2, "mandatory over threshold");
        Path baseline = temp.resolve("size-baseline.tsv");
        QualityPolicy.writeBaseline(baseline, size(601, 41), List.of());
        require(QualityPolicy.check(size(601, 41), List.of(), baseline, false).isEmpty(), "temporary baseline");
        require(QualityPolicy.check(size(601, 41), List.of(), baseline, true).size() == 2, "strict sizes ignore allowance");
        require(QualityPolicy.check(size(602, 42), List.of(), baseline, false).size() == 2, "size growth");
        require(QualityPolicy.check(size(500, 20), List.of(), baseline, false).size() == 2, "prune resolved baseline");
        Path clones = temp.resolve("clone-baseline.tsv");
        var snapshot = new SourceInventory.Snapshot(List.of(a, b), List.of());
        QualityPolicy.writeBaseline(clones, snapshot, List.of(match));
        require(QualityPolicy.check(snapshot, List.of(match), clones, false).isEmpty(), "clone baseline");
        var c = source(lexer, "src/java/C.java", three);
        var added = DuplicateScan.scan("all-java", List.of(a, b, c), lexer);
        require(!QualityPolicy.check(new SourceInventory.Snapshot(List.of(a, b, c), List.of()), List.of(added), clones, false).isEmpty(), "new copy");
        var single = DuplicateScan.scan("all-java", List.of(a), lexer);
        require(!QualityPolicy.check(new SourceInventory.Snapshot(List.of(a), List.of()), List.of(single), clones, false).isEmpty(), "prune removed clone");
        Path inventoryRoot = temp.resolve("inventory");
        Path nested = inventoryRoot.resolve("src/java/example/build/NamedBuild.java");
        Files.createDirectories(nested.getParent());
        Files.writeString(nested, "class NamedBuild {}\n");
        Path generated = inventoryRoot.resolve("build/generated/Generated.java");
        Files.createDirectories(generated.getParent());
        Files.writeString(generated, "class Generated {}\n");
        var exclusions = java.util.Set.copyOf(Files.readAllLines(Path.of(args[1])));
        var inventory = SourceInventory.read(inventoryRoot, new JavaLines(), exclusions);
        require(inventory.files().size() == 1 && inventory.files().getFirst().path().endsWith("NamedBuild.java"), "path-scoped exclusions");
        System.out.println("Quality checks passed: " + checks);
    }
}
