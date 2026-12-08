package net.methanium.veiled.gradle.architecture;

import java.util.List;
import java.util.regex.Pattern;

public final class WireDependencyBoundary {
    private static final Pattern EDGE = Pattern.compile("^\\s*(\\S+)\\s+->\\s+(\\S+)");
    private static final String BASE = "net.methanium.veiled.";
    private static final List<String> WIRE_ORIGINS = List.of(
        BASE + "network.view.", BASE + "network.codec.", BASE + "network.payload.",
        BASE + "spatial.navigation.", BASE + "spatial.acoustic.");
    private static final List<String> IMPLEMENTATION_TARGETS = List.of(
        BASE + "server.", BASE + "client.", BASE + "infrastructure.");

    private WireDependencyBoundary() {}

    public static List<String> violations(String jdepsOutput) {
        return jdepsOutput.lines().filter(line -> {
            var edge = EDGE.matcher(line);
            if (!edge.find() || WIRE_ORIGINS.stream().noneMatch(edge.group(1)::startsWith)) return false;
            return line.contains("not found") || IMPLEMENTATION_TARGETS.stream().anyMatch(edge.group(2)::startsWith);
        }).toList();
    }
}
