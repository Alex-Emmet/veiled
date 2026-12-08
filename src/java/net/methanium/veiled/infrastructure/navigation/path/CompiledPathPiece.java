package net.methanium.veiled.infrastructure.navigation.path;

import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import java.util.List;
import java.util.Objects;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public record CompiledPathPiece(Vec3 from, TraversalType traversal, double cost, List<Vec3> passage, List<BlockPos> portals) {
    private static final double MAX_COST = 16;

    public CompiledPathPiece {
        Objects.requireNonNull(traversal);
        passage = List.copyOf(passage);
        portals = portals.stream().map(BlockPos::immutable).distinct().sorted().toList();
        if (!validPosition(from) || passage.isEmpty() || passage.size() > 4 || portals.size() > 16
                || passage.stream().anyMatch(point -> !validPosition(point)) || !Double.isFinite(cost) || cost <= 0 || cost > MAX_COST
                || Math.abs(cost - traversal.passageCost(from, passage)) > 1e-9) {
            throw new IllegalArgumentException("Invalid compiled path piece");
        }
    }

    public Vec3 to() {
        return passage.getLast();
    }

    static boolean validPosition(Vec3 point) {
        return NavigationPage.validPoint(point);
    }
}
