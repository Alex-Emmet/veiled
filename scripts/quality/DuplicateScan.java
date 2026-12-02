package quality;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class DuplicateScan {
    public record Triple(int a, int b, int c) {}
    private record Start(int file, int offset) {}
    public record Occurrence(String path, List<Integer> physicalLines) {
        public int firstLine() { return physicalLines.getFirst(); }
        public int lastLine() { return physicalLines.getLast(); }
    }
    public record Group(String fingerprint, List<Integer> lineIds, List<Occurrence> occurrences) {}
    public record Result(String scope, List<SourceInventory.Source> files,
                         List<BitSet> coverage, List<Group> groups) {
        public int eligibleLines() { return files.stream().mapToInt(f -> f.lines().retained().size()).sum(); }
        public int affectedLines() { return coverage.stream().mapToInt(BitSet::cardinality).sum(); }
        public int occurrences() { return groups.stream().mapToInt(g -> g.occurrences().size()).sum(); }
    }
    private DuplicateScan() {}

    public static Result scan(String scope, List<SourceInventory.Source> files, JavaLines lexer) {
        Map<Triple, List<Start>> triples = new LinkedHashMap<>();
        List<BitSet> windows = new ArrayList<>(), coverage = new ArrayList<>();
        for (int file = 0; file < files.size(); file++) {
            windows.add(new BitSet());
            coverage.add(new BitSet());
            var lines = files.get(file).lines().retained();
            for (int at = 0; at + 3 <= lines.size(); at++) {
                triples.computeIfAbsent(triple(lines, at), ignored -> new ArrayList<>()).add(new Start(file, at));
            }
        }
        Map<List<Integer>, Triple> repeated = new LinkedHashMap<>();
        for (var entry : triples.entrySet()) {
            List<Start> positions = entry.getValue();
            if (positions.size() < 2) continue;
            for (Start start : positions) windows.get(start.file()).set(start.offset(), start.offset() + 3);
            for (int a = 0; a < positions.size(); a++) {
                Start left = positions.get(a);
                var leftLines = files.get(left.file()).lines().retained();
                for (int b = a + 1; b < positions.size(); b++) {
                    Start right = positions.get(b);
                    var rightLines = files.get(right.file()).lines().retained();
                    if (left.offset() > 0 && right.offset() > 0
                            && leftLines.get(left.offset() - 1).id() == rightLines.get(right.offset() - 1).id()) continue;
                    int length = 3;
                    while (left.offset() + length < leftLines.size() && right.offset() + length < rightLines.size()
                            && leftLines.get(left.offset() + length).id() == rightLines.get(right.offset() + length).id()) length++;
                    List<Integer> ids = leftLines.subList(left.offset(), left.offset() + length)
                        .stream().map(JavaLines.Line::id).toList();
                    repeated.putIfAbsent(ids, entry.getKey());
                }
            }
        }
        List<Group> groups = new ArrayList<>();
        for (var entry : repeated.entrySet()) {
            List<Integer> ids = entry.getKey();
            List<Occurrence> occurrences = new ArrayList<>();
            for (Start start : triples.get(entry.getValue())) {
                var source = files.get(start.file());
                var lines = source.lines().retained();
                if (!matches(lines, start.offset(), ids)) continue;
                coverage.get(start.file()).set(start.offset(), start.offset() + ids.size());
                occurrences.add(new Occurrence(source.path(), lines.subList(start.offset(), start.offset() + ids.size())
                    .stream().map(JavaLines.Line::physical).toList()));
            }
            if (occurrences.size() < 2) throw new IllegalStateException("Non-repeated group");
            groups.add(new Group(fingerprint(ids, lexer), ids, List.copyOf(occurrences)));
        }
        for (int file = 0; file < files.size(); file++) {
            if (!coverage.get(file).equals(windows.get(file))) {
                throw new IllegalStateException("Triplet/group coverage mismatch: " + files.get(file).path());
            }
        }
        groups.sort(Comparator.<Group>comparingInt(g -> g.lineIds().size()).reversed()
            .thenComparing(Group::fingerprint));
        return new Result(scope, List.copyOf(files), List.copyOf(coverage), List.copyOf(groups));
    }
    private static Triple triple(List<JavaLines.Line> lines, int at) {
        return new Triple(lines.get(at).id(), lines.get(at + 1).id(), lines.get(at + 2).id());
    }
    private static boolean matches(List<JavaLines.Line> lines, int at, List<Integer> ids) {
        if (at + ids.size() > lines.size()) return false;
        for (int i = 0; i < ids.size(); i++) if (lines.get(at + i).id() != ids.get(i)) return false;
        return true;
    }
    private static String fingerprint(List<Integer> ids, JavaLines lexer) {
        // Length prefixes preserve token and line boundaries. Matching above uses full equality.
        StringBuilder canonical = new StringBuilder();
        for (int id : ids) {
            List<String> tokens = lexer.tokens(id);
            canonical.append(tokens.size()).append(':');
            for (String token : tokens) canonical.append(token.length()).append(':').append(token);
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}
