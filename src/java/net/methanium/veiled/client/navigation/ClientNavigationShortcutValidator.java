package net.methanium.veiled.client.navigation;

import java.util.HashMap;
import java.util.Map;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBlockPolicy;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.minecraft.core.BlockPos;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

final class ClientNavigationShortcutValidator {
    private final ClientLevel level;
    private final net.methanium.veiled.position.boundary.CompiledMovementPlan boundary;
    private final Map<Long, Integer> portalIds = new HashMap<>();
    private final NavigationAccessSnapshot access;

    ClientNavigationShortcutValidator(ClientLevel level, NavigationGraph graph, NavigationAccessSnapshot access,
            net.methanium.veiled.position.boundary.CompiledMovementPlan boundary) {
        this.level = level;
        this.boundary = boundary;
        this.access = access;
        for (int i = 0; i < graph.portals().size(); i++) portalIds.put(graph.portals().get(i).asLong(), i);
    }

    boolean canWalk(Vec3 from, Vec3 to) {
        if (Math.abs(from.y - to.y) > .02 || from.distanceToSqr(to) > 64 || !access.permitted()) return false;
        if (!net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance.allows(
                boundary, from, java.util.List.of(to))) return false;
        int steps = Math.max(1, (int) Math.ceil(from.distanceTo(to) / .25));
        for (int i = 0; i <= steps; i++) {
            Vec3 feet = from.lerp(to, i / (double) steps);
            var position = BlockPos.containing(feet.x, feet.y, feet.z);
            if (!level.isOutsideBuildHeight(position)
                    && level.getWorldBorder().isWithinBounds(position)
                    && bodyClear(feet) && supported(feet)) continue;
            return false;
        }
        return true;
    }

    private boolean bodyClear(Vec3 feet) {
        AABB body = new AABB(feet.x - .3, feet.y + .00001, feet.z - .3,
            feet.x + .3, feet.y + 1.8 - .00001, feet.z + .3);
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(body.minX, body.minY, body.minZ),
                BlockPos.containing(Math.nextDown(body.maxX), Math.nextDown(body.maxY), Math.nextDown(body.maxZ)))) {
            if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) return false;
            var state = level.getBlockState(pos);
            var kind = NavigationBlockPolicy.classify(level, pos, state);
            if (kind == NavigationBlockPolicy.Kind.AIR || kind == NavigationBlockPolicy.Kind.CARPET
                    || kind == NavigationBlockPolicy.Kind.LADDER) continue;
            if (kind == NavigationBlockPolicy.Kind.HAZARD) return false;
            if (kind == NavigationBlockPolicy.Kind.DOOR) {
                Integer id = portalIds.get(pos.asLong());
                if (id == null || access.blockedPortals().contains(id)) return false;
                state = state.setValue(DoorBlock.OPEN, true);
            }
            if (kind == NavigationBlockPolicy.Kind.TRAPDOOR && state.is(net.minecraft.tags.BlockTags.WOODEN_TRAPDOORS)) {
                Integer id = portalIds.get(pos.asLong());
                if (id == null || access.blockedPortals().contains(id)) return false;
                state = state.setValue(TrapDoorBlock.OPEN, true);
            }
            for (var local : state.getCollisionShape(level, pos, CollisionContext.empty()).toAabbs())
                if (local.move(pos).intersects(body)) return false;
        }
        return true;
    }

    private boolean supported(Vec3 feet) {
        AABB footprint = new AABB(feet.x - .3, feet.y - .035, feet.z - .3,
            feet.x + .3, feet.y + .00001, feet.z + .3);
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(footprint.minX, footprint.minY, footprint.minZ),
                BlockPos.containing(Math.nextDown(footprint.maxX), Math.nextDown(footprint.maxY), Math.nextDown(footprint.maxZ)))) {
            if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) return false;
            var state = level.getBlockState(pos);
            var kind = NavigationBlockPolicy.classify(level, pos, state);
            if (kind == NavigationBlockPolicy.Kind.HAZARD) return false;
            if (kind == NavigationBlockPolicy.Kind.DOOR) state = state.setValue(DoorBlock.OPEN, true);
            if (kind == NavigationBlockPolicy.Kind.TRAPDOOR && state.is(net.minecraft.tags.BlockTags.WOODEN_TRAPDOORS))
                state = state.setValue(TrapDoorBlock.OPEN, true);
            if (kind == NavigationBlockPolicy.Kind.AIR || kind == NavigationBlockPolicy.Kind.CARPET
                    || kind == NavigationBlockPolicy.Kind.LADDER) continue;
            for (var local : state.getCollisionShape(level, pos, CollisionContext.empty()).toAabbs()) {
                var shape = local.move(pos);
                if (Math.abs(shape.maxY - feet.y) < .035 && shape.intersects(footprint)) return true;
            }
        }
        return false;
    }
}
