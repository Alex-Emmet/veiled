import java.io.PrintWriter;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.core.CoreContent;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;

/** Single-threaded configuration benchmarks. No timing assertions or Minecraft world startup. */
public final class RosterBenchmark {
    private record Findings(boolean feasible, Set<String> impossible, Set<String> guaranteed, Set<RosterScenario> scenarios) {}
    private record Counts(long queries, long cacheHits, long fillCalls, long searchNodes) {
        Counts minus(Counts before) {
            return new Counts(queries - before.queries, cacheHits - before.cacheHits,
                fillCalls - before.fillCalls, searchNodes - before.searchNodes);
        }
    }

    private static final class Run {
        private final ContentCatalog content;
        private final Object planner;
        private final RosterSampler sampler;
        private final RosterAnalysisService analysis;
        private Counts bookTotals = new Counts(0, 0, 0, 0);
        private String marginalFrequencies = "";

        Run(ContentCatalog content, Class<?> type) throws ReflectiveOperationException {
            this.content = content;
            planner = type.getConstructor(ContentCatalog.class).newInstance(content);
            analysis = planner instanceof RosterPlanner current ? new RosterAnalysisService(current) : null;
            sampler = new RosterSampler(content, new RosterPlanner(content));
        }

        Findings analyze(RosterConfiguration configuration) {
            int count = configuration.publicCounts().total();
            if (analysis != null) {
                var result = analysis.analyze(configuration, count);
                var scenarios = analysis.publicScenarios(configuration, count);
                // The book's guaranteed-role lookup shares this result.
                if (analysis.analyze(configuration, count) != result) throw new AssertionError("Analysis was not reused");
                return new Findings(result.feasible(), result.impossibleRoles(), result.guaranteedRoles(), Set.copyOf(scenarios));
            }
            boolean feasible = ((Optional<?>) invoke(planner, "findAny", configuration, count)).isPresent();
            Set<String> impossible = new HashSet<>();
            Set<String> guaranteed = new HashSet<>();
            if (feasible) {
                for (String id : configuration.possibleRoleIds().stream().sorted().toList()) {
                    if (((Optional<?>) invoke(planner, "findIncluding", configuration, count, id)).isEmpty()) impossible.add(id);
                    else if (((Optional<?>) invoke(planner, "findExcluding", configuration, count, id)).isEmpty()) guaranteed.add(id);
                }
            }
            @SuppressWarnings("unchecked")
            var scenarios = (List<RosterScenario>) invoke(planner, "publicScenarios", configuration, count);
            try {
                Object book = planner.getClass().getConstructor(ContentCatalog.class).newInstance(content);
                Set<String> bookGuaranteed = new HashSet<>();
                if (((Optional<?>) invoke(book, "findAny", configuration, count)).isPresent()) {
                    for (String id : configuration.possibleRoleIds().stream().sorted().toList()) {
                        if (((Optional<?>) invoke(book, "findExcluding", configuration, count, id)).isEmpty()) bookGuaranteed.add(id);
                    }
                }
                if (!guaranteed.equals(bookGuaranteed)) throw new AssertionError("Book guarantees differ");
                var counts = diagnostics(book);
                bookTotals = new Counts(bookTotals.queries + counts.queries, bookTotals.cacheHits + counts.cacheHits,
                    bookTotals.fillCalls + counts.fillCalls, bookTotals.searchNodes + counts.searchNodes);
            } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
            return new Findings(feasible, Set.copyOf(impossible), Set.copyOf(guaranteed), Set.copyOf(scenarios));
        }

        Counts counts() {
            var counts = diagnostics(planner);
            return new Counts(counts.queries + bookTotals.queries, counts.cacheHits + bookTotals.cacheHits,
                counts.fillCalls + bookTotals.fillCalls, counts.searchNodes + bookTotals.searchNodes);
        }

        void prepare(RosterConfiguration configuration) {
            sampler.calibrate(configuration, configuration.publicCounts().total(), List.of(),
                RosterSamplingRules.unrestricted());
        }

        void allocate(RosterConfiguration configuration) {
            prepare(configuration);
            Map<String, Integer> frequencies = new LinkedHashMap<>();
            for (int seed = 0; seed < 10; seed++) {
                var plan = sampler.sample(configuration, configuration.publicCounts().total(), List.of(),
                    RosterSamplingRules.unrestricted(), new Random(seed));
                if (!RosterPreflight.validate(configuration, new RoleRoster(Map.of(), plan.selectedRoles(), plan.actualCounts()), content).isEmpty())
                    throw new AssertionError("Invalid allocation at seed " + seed);
                plan.selectedRoles().stream().map(role -> RoleSamplingIdentity.of(role.id())).distinct()
                    .forEach(identity -> frequencies.merge(identity, 1, Integer::sum));
            }
            marginalFrequencies = frequencies.toString();
        }

        RosterSampler.Diagnostics samplerDiagnostics() { return sampler.diagnostics(); }
        String marginalFrequencies() { return marginalFrequencies; }
    }

    private static Object invoke(Object object, String method, Object... arguments) {
        try {
            Class<?>[] types = java.util.Arrays.stream(arguments).map(value -> value instanceof Integer ? int.class
                : value instanceof List<?> ? List.class : value.getClass()).toArray(Class<?>[]::new);
            return object.getClass().getMethod(method, types).invoke(object, arguments);
        } catch (ReflectiveOperationException failure) { throw new IllegalStateException(method, failure); }
    }

    private static Counts diagnostics(Object planner) {
        Object value = invoke(planner, "diagnostics");
        return new Counts((long) invoke(value, "queries"), (long) invoke(value, "cacheHits"),
            (long) invoke(value, "fillCalls"), (long) invoke(value, "searchNodes"));
    }

    private static <T> T measure(PrintWriter output, String name, String solver, String phase,
            RosterConfiguration configuration, Run run, Supplier<T> work) {
        var threads = ManagementFactory.getThreadMXBean();
        var allocations = threads instanceof com.sun.management.ThreadMXBean bean && bean.isThreadAllocatedMemorySupported() ? bean : null;
        if (allocations != null && !allocations.isThreadAllocatedMemoryEnabled()) allocations.setThreadAllocatedMemoryEnabled(true);
        if (threads.isCurrentThreadCpuTimeSupported() && !threads.isThreadCpuTimeEnabled()) threads.setThreadCpuTimeEnabled(true);
        long thread = Thread.currentThread().threadId();
        var before = run.counts();
        var samplerBefore = run.samplerDiagnostics();
        long bytes = allocations == null ? -1 : allocations.getThreadAllocatedBytes(thread);
        long cpu = threads.isCurrentThreadCpuTimeSupported() ? threads.getCurrentThreadCpuTime() : -1;
        long wall = System.nanoTime();
        T result = work.get();
        wall = System.nanoTime() - wall;
        cpu = cpu < 0 ? -1 : threads.getCurrentThreadCpuTime() - cpu;
        bytes = bytes < 0 ? -1 : allocations.getThreadAllocatedBytes(thread) - bytes;
        var counts = run.counts().minus(before);
        var samplerAfter = run.samplerDiagnostics();
        var slots = configuration.publicCounts();
        output.printf("%s,%s,%s,%d,%d/%d/%d/%d,%s,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%s,%.5f,%s%n", name, solver, phase,
            slots.total(), slots.villagers(), slots.burdeners(), slots.accomplices(), slots.instigators(),
            String.join("|", configuration.possibleRoleIds().stream().sorted().toList()), wall, cpu, bytes,
            counts.queries, counts.cacheHits, counts.fillCalls, counts.searchNodes,
            samplerAfter.proposals() - samplerBefore.proposals(), samplerAfter.accepted() - samplerBefore.accepted(),
            samplerAfter.rejected() - samplerBefore.rejected(),
            samplerAfter.exactFallbacks() - samplerBefore.exactFallbacks(), samplerAfter.calibrationIterations(),
            run.marginalFrequencies(), samplerAfter.maximumMarginalDifference(),
            Boolean.toString(samplerAfter.calibrationConverged()));
        output.flush();
        return result;
    }

    public static void main(String[] args) throws Exception {
        CoreContent.initialize();
        net.methanium.veiled.config.PresetRegistry.initialize();
        var content = ContentCatalog.fromRegistries();
        Map<String, RosterConfiguration> cases = new LinkedHashMap<>();
        for (var preset : content.presets().values().stream().sorted(java.util.Comparator.comparing(net.methanium.veiled.config.RosterPreset::id)).toList()) {
            for (int count : java.util.stream.Stream.of(preset.minimumPlayers(), 8, 12, preset.maximumPlayers()).distinct().sorted().toList()) {
                if (preset.supports(count)) cases.put(preset.id() + "-" + count, content.resolvePreset(preset, count));
            }
        }
        for (int count : List.of(5, 8, 12, 15)) cases.put("all-roles-" + count,
            new RosterConfiguration(content.preset("auto_standard").countsFor(count), content.roles().keySet()));
        cases.put("interacting", new RosterConfiguration(new RosterCounts(2, 1, 1, 1), Set.of(
            "washerwoman", "librarian", "investigator", "chef", "empath", "fortune_teller", "monk", "soldier",
            "drunk", "recluse", "saint", "baron", "godfather", "poisoner", "spy", "imp", "fang_gu")));
        cases.put("infeasible", new RosterConfiguration(new RosterCounts(0, 0, 4, 1), Set.of("monk", "chef", "imp")));
        Class<?> baseline = args.length > 1 ? Class.forName(args[1]) : null;
        Path path = Path.of(args[0]);
        Files.createDirectories(path.getParent());
        try (var output = new PrintWriter(Files.newBufferedWriter(path))) {
            output.println("case,solver,phase,players,archetypeCounts,roles,wallNanos,cpuNanos,allocatedBytes,queries,cacheHits,fillCalls,searchNodes,proposals,accepted,rejected,exactFallbacks,calibrationIterations,marginalFrequencies,maxMarginalDifference,calibrationConverged");
            for (var entry : cases.entrySet()) {
                var configuration = entry.getValue();
                var current = new Run(content, RosterPlanner.class);
                var cold = measure(output, entry.getKey(), "current", "cold", configuration, current, () -> current.analyze(configuration));
                var warm = measure(output, entry.getKey(), "current", "warm", configuration, current, () -> current.analyze(configuration));
                if (!cold.equals(warm)) throw new AssertionError("Warm analysis changed " + entry.getKey());
                measure(output, entry.getKey(), "sampler", "cold-preparation", configuration, current, () -> { current.prepare(configuration); return null; });
                measure(output, entry.getKey(), "sampler", "warm-preparation", configuration, current, () -> { current.prepare(configuration); return null; });
                if (baseline != null) {
                    var old = new Run(content, baseline);
                    for (var phase : List.of("cold", "warm")) {
                        var expected = measure(output, entry.getKey(), "baseline", phase, configuration, old, () -> old.analyze(configuration));
                        if (!cold.equals(expected)) throw new AssertionError("Baseline differs for " + entry.getKey());
                    }
                    if (cold.feasible) measure(output, entry.getKey(), "baseline", "allocation", configuration, old, () -> { old.allocate(configuration); return null; });
                }
                if (cold.feasible) measure(output, entry.getKey(), "current", "allocation", configuration, current, () -> { current.allocate(configuration); return null; });
            }
        }
        System.out.println("Roster benchmark: " + cases.size() + " configurations, results in " + path);
    }
}
