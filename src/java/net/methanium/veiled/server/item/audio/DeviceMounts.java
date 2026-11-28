package net.methanium.veiled.server.item.audio;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.block.MountedDeviceEntity;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public final class DeviceMounts {
    public record Mount(UUID item, UUID owner, ItemLocation.Placed location, Vec3 point, Direction face,
            List<AABB> boxes, AABB bounds) {
        Vec3 audioPoint() {
            return bounds.getCenter();
        }
    }

    private record Display(Mount mount, MountedDeviceEntity entity) {}

    private static final int LIMIT = 16;
    private static final int RESOLUTION = ItemLocation.Mount.RESOLUTION;
    private final ServerLevel level;
    private final Map<UUID, Display> displays = new HashMap<>();

    DeviceMounts(ServerLevel level) {
        this.level = level;
    }

    public Mount prepare(UUID item, UUID owner, BlockHitResult hit) {
        if (displays.size() >= LIMIT || displays.containsKey(item)) return null;

        var face = hit.getDirection();
        var surface = hit.getLocation();
        long x = quantize(surface.x(), face.getStepX());
        long y = quantize(surface.y(), face.getStepY());
        long z = quantize(surface.z(), face.getStepZ());
        var point = new Vec3((double) x / RESOLUTION, (double) y / RESOLUTION, (double) z / RESOLUTION);
        var cell = BlockPos.containing(point);
        var offset = new ItemLocation.Mount(Math.floorMod(x, RESOLUTION), Math.floorMod(y, RESOLUTION),
            Math.floorMod(z, RESOLUTION));
        var location = new ItemLocation.Placed(level.dimension().identifier().toString(), cell.getX(), cell.getY(),
            cell.getZ(), ItemLocation.Face.valueOf(face.name()), offset);
        var boxes = MountedDeviceEntity.boxes(point, face);
        var bounds = boxes.stream().reduce(AABB::minmax).orElseThrow();
        if (!fits(boxes, bounds)) return null;

        return new Mount(item, owner, location, point, face, boxes, bounds);
    }

    private static long quantize(double coordinate, int normal) {
        double fixed = coordinate * RESOLUTION;
        return switch (normal) {
            case -1 -> (long) Math.floor(fixed);
            case 1 -> (long) Math.ceil(fixed);
            default -> Math.round(fixed);
        };
    }

    private boolean fits(List<AABB> boxes, AABB bounds) {
        if (!level.getWorldBorder().isWithinBounds(bounds)) return false;

        var min = BlockPos.containing(bounds.minX, bounds.minY, bounds.minZ);
        var max = BlockPos.containing(bounds.maxX, bounds.maxY, bounds.maxZ);
        if (!level.isInWorldBounds(min) || !level.isInWorldBounds(max)) return false;
        for (var cell : BlockPos.betweenClosed(min.offset(-1, -1, -1), max.offset(1, 1, 1))) {
            if (!loaded(cell)) return false;
            var state = level.getBlockState(cell);
            if (overlaps(cell, state, boxes) || state.hasProperty(BlockStateProperties.OPEN)
                    && overlaps(cell, state.cycle(BlockStateProperties.OPEN), boxes)) return false;
        }
        for (var display : displays.values()) {
            if (!display.mount().bounds().intersects(bounds)) continue;
            if (display.mount().boxes().stream().anyMatch(other -> boxes.stream().anyMatch(other::intersects))) return false;
        }

        return true;
    }

    private boolean overlaps(BlockPos cell, BlockState state, List<AABB> boxes) {
        for (var part : state.getCollisionShape(level, cell).toAabbs()) {
            if (boxes.stream().anyMatch(part.move(cell)::intersects)) return true;
        }
        for (var part : state.getShape(level, cell).toAabbs()) {
            if (boxes.stream().anyMatch(part.move(cell)::intersects)) return true;
        }
        return false;
    }

    public boolean install(Mount mount) {
        if (displays.size() >= LIMIT || displays.containsKey(mount.item()) || !fits(mount.boxes(), mount.bounds())) return false;

        var entity = spawn(mount);
        if (entity == null) return false;

        displays.put(mount.item(), new Display(mount, entity));
        return true;
    }

    private MountedDeviceEntity spawn(Mount mount) {
        var entity = MountedDeviceEntity.create(level, mount.point(), mount.face());
        boolean added = false;
        try {
            added = level.addFreshEntity(entity);
            return added ? entity : null;
        } finally {
            if (!added) entity.discard();
        }
    }

    public boolean remove(Mount mount) {
        var current = displays.get(mount.item());
        if (current == null || current.mount() != mount) return false;

        current.entity().discard();
        displays.remove(mount.item());
        return true;
    }

    public Mount target(ServerPlayer player, Entity entity, Vec3 clicked) {
        if (entity.level() != level || entity.isRemoved()) return null;

        var mount = displays.values().stream().filter(display -> display.entity() == entity)
            .map(Display::mount).findFirst().orElse(null);
        if (mount == null) return null;

        var eye = player.getEyePosition();
        double reach = player.entityInteractionRange();
        Vec3 direction = player.getViewVector(1);
        if (clicked != null) {
            var delta = clicked.subtract(eye);
            if (!(delta.lengthSqr() <= reach * reach)) return null;
            direction = delta.normalize();
        }
        var limit = eye.add(direction.scale(reach));
        var closest = mount.boxes().stream().map(box -> box.clip(eye, limit)).flatMap(Optional::stream)
            .min(Comparator.comparingDouble(eye::distanceToSqr)).orElse(null);
        if (closest == null) return null;

        var block = level.clip(new ClipContext(eye, closest, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        return block.getType() == HitResult.Type.MISS || block.getLocation().distanceToSqr(eye) >= closest.distanceToSqr(eye)
            ? mount : null;
    }

    Mount available(UUID item) {
        var display = displays.get(item);
        return display == null || display.entity().isRemoved() || !loaded(BlockPos.containing(display.mount().point()))
            ? null : display.mount();
    }

    void refresh() {
        displays.replaceAll((id, display) -> {
            var mount = display.mount();
            if (!display.entity().isRemoved() || !loaded(BlockPos.containing(mount.point()))) return display;

            var replacement = spawn(mount);
            return replacement == null ? display : new Display(mount, replacement);
        });
    }

    private boolean loaded(BlockPos cell) {
        return level.getChunkSource().getChunkNow(cell.getX() >> 4, cell.getZ() >> 4) != null;
    }

    void close() {
        displays.values().forEach(display -> display.entity().discard());
        displays.clear();
    }
}
