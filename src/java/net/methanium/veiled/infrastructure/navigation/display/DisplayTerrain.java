package net.methanium.veiled.infrastructure.navigation.display;

import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import net.methanium.veiled.infrastructure.navigation.geometry.WorldCollisionAdapter;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

/** What a shortcut is checked against. A null boundary is unbounded, and no shortcut enters an avoided area. */
public record DisplayTerrain(WorldCollisionAdapter world, Predicate<BlockPos> doors, CompiledMovementPlan boundary,
        List<AABB> avoided) {
    public DisplayTerrain {
        Objects.requireNonNull(world);
        Objects.requireNonNull(doors);
        avoided = List.copyOf(avoided);
    }
}
