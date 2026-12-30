package net.methanium.veiled.baseline;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.client.navigation.ClientNavigationService;
import net.methanium.veiled.client.navigation.GuidanceRoute;
import net.methanium.veiled.client.navigation.NavigationPathRenderer;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceSnapshot;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/** Answers measurement requests that scripts/navigation-baseline.mjs drops into the game directory. */
public final class NavigationBaselineProbe implements ClientModInitializer {
    private record Metric(long count, double totalMs, double maxMs) {}
    private record Frames(int count, double meanMs, double p50Ms, double p95Ms, double p99Ms, double maxMs) {}

    public static long fragments, fragmentBytes;

    private final Gson gson = new Gson();
    private final Path directory = FabricLoader.getInstance().getGameDir().resolve("baseline");
    private final List<Map<String, Object>> timeline = new ArrayList<>();
    private long[] frames = new long[4096];
    private int frameCount, walkTicks;
    private float walkYaw;
    private long lastFrame, started = System.nanoTime();
    private String last = "";

    @Override public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        LevelRenderEvents.COLLECT_SUBMITS.register(ignored -> frame());
    }

    private void frame() {
        long now = System.nanoTime();
        if (lastFrame != 0) {
            if (frameCount == frames.length) frames = Arrays.copyOf(frames, frames.length * 2);
            frames[frameCount++] = now - lastFrame;
        }
        lastFrame = now;
    }

    private void tick(Minecraft client) {
        if (client.player != null && client.gui.screen() != null) client.gui.setScreen(null);
        observe(client);
        walk(client);

        var request = directory.resolve("request.json");
        if (!Files.exists(request)) return;
        try {
            var command = JsonParser.parseString(Files.readString(request)).getAsJsonObject();
            Files.delete(request);
            answer(command.get("id").getAsString(), run(client, command));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private Object run(Minecraft client, JsonObject command) {
        return switch (command.get("action").getAsString()) {
            case "state" -> state(client);
            case "reset" -> {
                PerformanceRegistry.shared.reset();
                fragments = fragmentBytes = 0;
                frameCount = 0;
                timeline.clear();
                last = "";
                started = System.nanoTime();
                yield Map.of();
            }
            case "report" -> report(client);
            case "command" -> {
                client.player.connection.sendCommand(command.get("line").getAsString());
                yield Map.of();
            }
            case "walk" -> {
                walkYaw = awayFromRoute(client, command.get("side").getAsInt());
                walkTicks = command.get("ticks").getAsInt();
                yield Map.of();
            }
            default -> throw new IllegalArgumentException("Unknown baseline action " + command);
        };
    }

    // A path outside the view is culled and never counts as drawn.
    private static void faceRoute(Minecraft client) {
        var route = route();
        if (route == null) return;
        var eye = client.player.getEyePosition();
        for (var point : route.route().waypoints()) {
            var offset = point.subtract(eye);
            if (offset.horizontalDistanceSqr() < 9) continue;
            client.player.setYRot((float) Math.toDegrees(Math.atan2(-offset.x, offset.z)));
            client.player.setXRot((float) -Math.toDegrees(Math.atan2(offset.y, offset.horizontalDistance())));
            return;
        }
    }

    // Turns ninety degrees from the nearest part of the shown route.
    private static float awayFromRoute(Minecraft client, int side) {
        var points = route().route().waypoints();
        var position = client.player.position();
        var direction = Vec3.ZERO;
        double nearest = Double.MAX_VALUE;
        for (int i = 1; i < points.size(); i++) {
            var span = points.get(i).subtract(points.get(i - 1));
            double distance = points.get(i - 1).add(span.scale(.5)).distanceToSqr(position);
            if (distance >= nearest || span.horizontalDistanceSqr() < 1e-6) continue;
            nearest = distance;
            direction = span;
        }
        return (float) Math.toDegrees(Math.atan2(-direction.x, direction.z)) + 90 * side;
    }

    private void walk(Minecraft client) {
        if (client.player == null) return;
        if (walkTicks == 0) {
            faceRoute(client);
            return;
        }
        walkTicks--;
        client.player.setYRot(walkYaw);
        client.options.keyUp.setDown(walkTicks > 0);
    }

    // Each entry marks a change in what the player is guided to or shown.
    private void observe(Minecraft client) {
        if (client.player == null) return;
        var target = ClientSpatialState.target();
        var route = route();
        var status = ClientNavigationService.status();
        var key = (target == null ? null : target.targetId()) + "/" + status + "/" + (route == null ? null : route.generation());
        if (key.equals(last)) return;
        last = key;
        var entry = new LinkedHashMap<String, Object>();
        entry.put("ms", (System.nanoTime() - started) / 1e6);
        entry.put("target", target == null ? null : target.targetId());
        entry.put("status", status.name());
        entry.put("route", route == null ? null : describe(route));
        entry.put("position", point(client.player.position()));
        timeline.add(entry);
    }

    private Map<String, Object> state(Minecraft client) {
        var result = new LinkedHashMap<String, Object>();
        var view = ClientGameState.view();
        var target = ClientSpatialState.target();
        var route = route();
        var wall = PerformanceRegistry.shared.snapshot().wall();
        result.put("phase", view == null ? null : view.phase().name());
        result.put("dimension", client.level == null ? null : client.level.dimension().identifier().toString());
        result.put("context", ClientSpatialState.context() == null ? null : ClientSpatialState.context().id().value().toString());
        result.put("position", client.player == null ? null : point(client.player.position()));
        result.put("grounded", client.player != null && client.player.onGround());
        result.put("target", target == null ? null : target.targetId());
        result.put("destination", target == null ? null : target.destination().anchor());
        result.put("status", ClientNavigationService.status().name());
        result.put("route", route == null ? null : describe(route));
        result.put("firstDraws", wall.get(PerformanceStage.NAVIGATION_FIRST_DRAW).count());
        result.put("rejoinDraws", wall.get(PerformanceStage.NAVIGATION_REJOIN_DRAW).count());
        result.put("walking", walkTicks > 0);
        return result;
    }

    private Map<String, Object> report(Minecraft client) {
        double elapsedMs = (System.nanoTime() - started) / 1e6;
        var snapshot = PerformanceRegistry.shared.snapshot();
        var result = state(client);
        result.put("elapsedMs", elapsedMs);
        result.put("wall", metrics(snapshot.wall()));
        result.put("execution", metrics(snapshot.execution()));
        result.put("queueWait", metrics(snapshot.queueWait()));
        var counters = new LinkedHashMap<String, Long>();
        snapshot.counters().forEach((counter, value) -> {
            if (value != 0 && counter.name().startsWith("NAVIGATION")) counters.put(counter.name(), value);
        });
        result.put("counters", counters);
        result.put("fragments", fragments);
        result.put("fragmentBytes", fragmentBytes);
        result.put("frames", frames());
        result.put("request", ClientNavigationService.lastRequestDiagnostics() == null ? null
            : ClientNavigationService.lastRequestDiagnostics().timing());
        result.put("diagnostics", String.valueOf(ClientNavigationService.lastRequestDiagnostics()));
        result.put("timeline", List.copyOf(timeline));
        return result;
    }

    private static Map<String, Metric> metrics(Map<PerformanceStage, PerformanceSnapshot.Metric> source) {
        var result = new LinkedHashMap<String, Metric>();
        source.forEach((stage, metric) -> {
            if (metric.count() != 0 && stage.name().startsWith("NAVIGATION"))
                result.put(stage.name(), new Metric(metric.count(), metric.totalNanos() / 1e6, metric.maximumNanos() / 1e6));
        });
        return result;
    }

    private Frames frames() {
        if (frameCount == 0) return null;
        var sorted = Arrays.copyOf(frames, frameCount);
        Arrays.sort(sorted);
        return new Frames(frameCount, Arrays.stream(sorted).average().orElseThrow() / 1e6, percentile(sorted, .5),
            percentile(sorted, .95), percentile(sorted, .99), sorted[sorted.length - 1] / 1e6);
    }

    private static double percentile(long[] sorted, double fraction) {
        return sorted[Math.max(0, (int) Math.ceil(sorted.length * fraction) - 1)] / 1e6;
    }

    private static Map<String, Object> describe(GuidanceRoute route) {
        double length = 0;
        var points = route.route().waypoints();
        for (int i = 1; i < points.size(); i++) length += points.get(i).distanceTo(points.get(i - 1));
        return Map.of("generation", route.generation(), "waypoints", points.size(), "windowBlocks", length,
            "middle", point(points.get(points.size() / 2)), "end", point(points.getLast()));
    }

    private static List<Double> point(Vec3 value) { return List.of(value.x, value.y, value.z); }

    private static GuidanceRoute route() {
        try {
            var field = NavigationPathRenderer.class.getDeclaredField("spatialGuidance");
            field.setAccessible(true);
            return (GuidanceRoute) field.get(null);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    // The script polls for the final name, so it never reads a partial answer.
    private void answer(String id, Object value) throws IOException {
        var pending = directory.resolve(id + ".tmp");
        Files.writeString(pending, gson.toJson(value));
        Files.move(pending, directory.resolve(id + ".json"), StandardCopyOption.ATOMIC_MOVE);
    }
}
