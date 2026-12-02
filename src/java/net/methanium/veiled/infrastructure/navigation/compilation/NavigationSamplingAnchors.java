package net.methanium.veiled.infrastructure.navigation.compilation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.spatial.SpatialDestinations;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

final class NavigationSamplingAnchors {
    private static final int TILE_SIZE = 4;
    private static final double CONNECTION_RADIUS = 1.5;

    record Anchor(double x, double z) {
        boolean lattice() {
            return x * 2 == Math.rint(x * 2) && z * 2 == Math.rint(z * 2);
        }
    }

    private final Map<Long, List<Anchor>> tiles = new HashMap<>();
    private final List<Anchor> all;

    NavigationSamplingAnchors(MapDefinition map) {
        this(legacyAnchors(map));
    }

    private static Set<Anchor> legacyAnchors(MapDefinition map) {
        var anchors = new LinkedHashSet<Anchor>();
        for (var target : SpatialDestinations.required(map)) anchors.add(new Anchor(target.x(), target.z()));
        for (var point : map.paths().points()) anchors.add(new Anchor(point.x(), point.z()));
        return anchors;
    }

    NavigationSamplingAnchors(Set<Anchor> anchors) {
        all = List.copyOf(anchors);
        for (var anchor : all) {
            tiles.computeIfAbsent(ChunkPos.pack(tile(anchor.x()), tile(anchor.z())), ignored -> new ArrayList<>()).add(anchor);
        }
    }

    List<Anchor> within(NavigationCompileWindow window) {
        if (window == null) return all;
        var anchors = new ArrayList<Anchor>();
        var center = window.center();
        for (int x = tile(center.minBlockX() - NavigationCompileWindow.NEIGHBOR);
                x <= tile(center.maxBlockX() + NavigationCompileWindow.NEIGHBOR); x++) {
            for (int z = tile(center.minBlockZ() - NavigationCompileWindow.NEIGHBOR);
                    z <= tile(center.maxBlockZ() + NavigationCompileWindow.NEIGHBOR); z++) {
                for (var anchor : tiles.getOrDefault(ChunkPos.pack(x, z), List.of())) {
                    if (window.containsColumn(anchor.x(), anchor.z())) anchors.add(anchor);
                }
            }
        }
        return anchors;
    }

    void addNearby(Vec3 point, Map<Anchor, List<NavigationNode>> landings, Set<NavigationNode> candidates) {
        if (landings.isEmpty()) return;
        for (int x = tile(point.x - CONNECTION_RADIUS); x <= tile(point.x + CONNECTION_RADIUS); x++) {
            for (int z = tile(point.z - CONNECTION_RADIUS); z <= tile(point.z + CONNECTION_RADIUS); z++) {
                for (var anchor : tiles.getOrDefault(ChunkPos.pack(x, z), List.of())) {
                    if (Math.hypot(point.x - anchor.x(), point.z - anchor.z()) <= CONNECTION_RADIUS) {
                        candidates.addAll(landings.getOrDefault(anchor, List.of()));
                    }
                }
            }
        }
    }

    static int tile(double coordinate) {
        return (int) Math.floor(coordinate / TILE_SIZE);
    }
}
