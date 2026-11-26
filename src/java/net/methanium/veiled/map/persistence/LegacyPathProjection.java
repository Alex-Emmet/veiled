package net.methanium.veiled.map.persistence;

import java.io.IOException;
import java.util.HashSet;
import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.PathSourceRepository.Allowance;
import net.methanium.veiled.map.persistence.PathSourceRepository.Configuration;
import net.methanium.veiled.map.persistence.PathSourceRepository.Destination;
import net.methanium.veiled.map.persistence.PathSourceRepository.Policy;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;

public final class LegacyPathProjection {
    private static final Allowance ALLOWANCE = new Allowance(64, 64 * 1_024, 128);

    private record Relationship(UUID destination, UUID point) {}
    private record DestinationPolicy(Destination destination, Configuration configuration) {}

    private LegacyPathProjection() {}

    public static void requireMatches(View pinned, MapDefinition definition, Runnable checkpoint) throws IOException {
        try (var legacy = new LegacySourceReader(definition, pinned.revision().mapId())) {
            if (!legacy.unresolvedBindings().isEmpty()) {
                throw new IOException("Compiler input has unresolved legacy bindings");
            }
            var expected = legacy.revision();
            var actual = pinned.revision();
            compare("points", new PathSourceScan<>(expected, legacy::points, ALLOWANCE),
                new PathSourceScan<>(actual, pinned::points, ALLOWANCE), Function.identity(), Function.identity(), checkpoint);
            compare("links", new PathSourceScan<>(expected, legacy::links, ALLOWANCE),
                new PathSourceScan<>(actual, pinned::links, ALLOWANCE), Function.identity(), Function.identity(), checkpoint);
            compare("approaches", new PathSourceScan<>(expected, legacy::approaches, ALLOWANCE),
                new PathSourceScan<>(actual, pinned::approaches, ALLOWANCE),
                approach -> new Relationship(approach.destinationId(), approach.pointId()),
                approach -> new Relationship(approach.destinationId(), approach.pointId()), checkpoint);
            compare("destinations and policies", new PathSourceScan<>(expected, legacy::destinations, ALLOWANCE),
                new PathSourceScan<>(actual, pinned::destinations, ALLOWANCE),
                destination -> policy(legacy, destination), destination -> policy(pinned, destination), checkpoint);
        }
    }

    public static void requireDestinationMatches(View pinned, MapDefinition definition, Runnable checkpoint) throws IOException {
        var remaining = new java.util.HashMap<UUID, Destination>();
        for (var destination : LegacySourceReader.destinations(definition)) {
            if (remaining.putIfAbsent(destination.id(), destination) != null) throw mismatch("destination identities");
        }
        var scan = new PathSourceScan<>(pinned.revision(), pinned::destinations, ALLOWANCE);
        while (!scan.exhausted()) {
            checkpoint.run();
            for (var destination : scan.nextPage()) {
                if (!destination.equals(remaining.remove(destination.id()))) throw mismatch("destination geometry and metadata");
            }
        }
        if (!remaining.isEmpty()) throw mismatch("destination geometry and metadata");
    }

    private static DestinationPolicy policy(View view, Destination destination) {
        var configuration = view.policy(destination.id()).map(Policy::configuration).orElse(Configuration.UNCONFIGURED);
        return new DestinationPolicy(destination, configuration);
    }

    private static <T, K> void compare(String section, PathSourceScan<T> legacy, PathSourceScan<T> pinned,
            Function<T, K> expected, Function<T, K> actual, Runnable checkpoint) throws IOException {
        var remaining = new HashSet<K>();
        while (!legacy.exhausted()) {
            checkpoint.run();
            for (var row : legacy.nextPage()) remaining.add(expected.apply(row));
        }
        while (!pinned.exhausted()) {
            checkpoint.run();
            for (var row : pinned.nextPage()) {
                if (!remaining.remove(actual.apply(row))) throw mismatch(section);
            }
        }
        if (!remaining.isEmpty()) throw mismatch(section);
    }

    private static IOException mismatch(String section) {
        return new IOException("Pinned path source differs from the compiler input: " + section);
    }
}
