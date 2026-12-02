package net.methanium.veiled.block;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Direction;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public final class MountedDeviceEntity extends Display.BlockDisplay {
    private static final EntityDataAccessor<Integer> FACE = SynchedEntityData.defineId(
        MountedDeviceEntity.class, EntityDataSerializers.INT);

    public MountedDeviceEntity(EntityType<?> type, Level level) {
        super(type, level);
        blocksBuilding = true;
    }

    public static MountedDeviceEntity create(ServerLevel level, Vec3 mount, Direction face) {
        return create(level, mount, face, false);
    }

    public static MountedDeviceEntity createWedge(ServerLevel level, Vec3 mount, Direction face) {
        return create(level, mount, face, true);
    }

    private static MountedDeviceEntity create(ServerLevel level, Vec3 mount, Direction face, boolean wedge) {
        var entity = new MountedDeviceEntity(VeiledBlocks.MOUNTED_DEVICE, level);
        entity.getEntityData().set(FACE, face.get3DDataValue());
        entity.setBlockState((wedge ? VeiledBlocks.DOOR_WEDGE : VeiledBlocks.BUG).defaultBlockState());
        entity.setPos(mount);
        entity.setTransformation(entity.geometry().transformation());
        return entity;
    }

    public static List<AABB> boxes(Vec3 mount, Direction face) {
        return MountedDeviceModel.forFace(face).boxes().stream().map(box -> box.move(mount)).toList();
    }

    public List<AABB> modelBoxes() {
        var origin = position();
        return geometry().boxes().stream().map(box -> box.move(origin)).toList();
    }

    public Optional<Vec3> clipModel(Vec3 start, Vec3 end) {
        return modelBoxes().stream().map(box -> box.contains(start) ? Optional.of(start) : box.clip(start, end))
            .flatMap(Optional::stream).min(Comparator.comparingDouble(start::distanceToSqr));
    }

    public Direction face() {
        return Direction.from3DDataValue(getEntityData().get(FACE));
    }

    public boolean isWedge() {
        return getBlockState().is(VeiledBlocks.DOOR_WEDGE);
    }

    private MountedDeviceModel.Geometry geometry() {
        var face = face();
        return isWedge() ? MountedDeviceModel.wedge(face.getAxis().isHorizontal() ? face : Direction.SOUTH)
            : MountedDeviceModel.forFace(face);
    }

    public boolean isTargetedBy(ServerPlayer player, Vec3 clicked) {
        if (level() != player.level() || isRemoved()) return false;

        var eye = player.getEyePosition();
        double reach = player.entityInteractionRange();
        Vec3 direction = player.getViewVector(1);
        if (clicked != null) {
            var delta = clicked.subtract(eye);
            if (!(delta.lengthSqr() <= reach * reach)) return false;
            direction = delta.normalize();
        }

        var closest = clipModel(eye, eye.add(direction.scale(reach))).orElse(null);
        if (closest == null) return false;

        var block = level().clip(new ClipContext(eye, closest, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        return block.getType() == HitResult.Type.MISS || block.getLocation().distanceToSqr(eye) >= closest.distanceToSqr(eye);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(FACE, Direction.UP.get3DDataValue());
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (FACE.equals(key) || isWedge()) setBoundingBox(makeBoundingBox(position()));
    }

    @Override
    protected AABB makeBoundingBox(Vec3 position) {
        return geometry().bounds().move(position);
    }

    @Override
    public boolean isPickable() {
        return !isRemoved();
    }

    @Override
    public boolean canBeCollidedWith(Entity mover) {
        return !isRemoved();
    }

    @Override
    public boolean canUsePortal(boolean allowPassengers) {
        return false;
    }
}
