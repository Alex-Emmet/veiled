package net.methanium.veiled.spatial.observe;

import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.Veiled;

/**
 * Opt-in navigation observe runner. {@code VEILED_NAVIGATION_OBSERVE} selects scenarios (names, globs, or {@code all});
 * without it the test does nothing, so the regular client suite is unaffected. See docs/navigation-observe.md.
 */
@SuppressWarnings("UnstableApiUsage")
public final class NavigationObserveClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext test) {
        var scenarios = NavigationObserveScenarios.select(System.getenv("VEILED_NAVIGATION_OBSERVE"));
        if (scenarios.isEmpty()) {
            Veiled.LOGGER.info("Navigation observe skipped; set VEILED_NAVIGATION_OBSERVE to a scenario name, glob, or all");
            return;
        }
        var root = outputRoot();
        boolean capture = !"0".equals(System.getenv("VEILED_NAVIGATION_OBSERVE_CAPTURE"));
        boolean assertExpectations = !"0".equals(System.getenv("VEILED_NAVIGATION_OBSERVE_ASSERT"));
        var summary = new LinkedHashMap<String, Object>();
        var failures = new ArrayList<String>();
        for (var scenario : scenarios) {
            Veiled.LOGGER.info("Navigation observe: running {}", scenario.name());
            var observation = NavigationObserver.run(test, scenario, root.resolve(scenario.name()), capture);
            var failed = new ArrayList<String>(observation.failures);
            var advisories = new ArrayList<String>();
            for (var outcome : observation.expectations) {
                if (outcome.passed()) continue;
                (outcome.required() ? failed : advisories).add(outcome.name());
            }
            var row = new LinkedHashMap<String, Object>();
            row.put("passed", failed.isEmpty());
            row.put("failed", failed);
            row.put("advisories", advisories);
            row.put("firstRouteTicks", observation.firstRouteTicks);
            row.put("firstRouteMs", observation.firstRouteMs);
            row.put("firstMinimumTicks", observation.firstMinimumTicks);
            row.put("firstMinimumMs", observation.firstMinimumMs);
            row.put("length", observation.routeFound() ? observation.route.length : null);
            row.put("points", observation.routeFound() ? observation.route.points : null);
            row.put("attachment", observation.attachment());
            row.put("diagnosticAttachments", observation.diagnostics.stream().map(value -> value.attachment())
                .filter(java.util.Objects::nonNull).distinct().toList());
            row.put("tail", observation.diagnostics.stream().map(value -> value.tail())
                .filter(java.util.Objects::nonNull).distinct().toList());
            row.put("physicalFallback", observation.diagnostics.stream().map(value -> value.physicalFallback())
                .filter(java.util.Objects::nonNull).distinct().toList());
            row.put("transferRetries", observation.counter("NAVIGATION_PAGE_TRANSFER_RETRIES"));
            row.put("arrived", observation.walk.arrived);
            summary.put(scenario.name(), row);
            if (!failed.isEmpty() && (assertExpectations || !observation.failures.isEmpty()))
                failures.add(scenario.name() + ": " + failed);
            Veiled.LOGGER.info("Navigation observe: {} {} {}", scenario.name(), failed.isEmpty() ? "passed" : "FAILED", row);
            write(root.resolve("summary.json"), summary);
        }
        if (!failures.isEmpty())
            throw new AssertionError("Navigation observe scenarios failed (reports in " + root + "):\n" + String.join("\n", failures));
    }

    /** {@code VEILED_NAVIGATION_OBSERVE_DIR}, or {@code build/navigation-observe} in the project that owns the run directory. */
    static Path outputRoot() {
        var configured = System.getenv("VEILED_NAVIGATION_OBSERVE_DIR");
        if (configured != null && !configured.isBlank()) return Path.of(configured).toAbsolutePath();
        for (var directory = FabricLoader.getInstance().getGameDir().toAbsolutePath(); directory != null; directory = directory.getParent())
            if (Files.isRegularFile(directory.resolve("settings.gradle"))) return directory.resolve("build/navigation-observe");
        return FabricLoader.getInstance().getGameDir().resolve("navigation-observe");
    }

    private static void write(Path path, Map<String, Object> summary) {
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(summary) + "\n");
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
