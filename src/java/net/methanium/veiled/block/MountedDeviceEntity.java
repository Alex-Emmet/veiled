package net.methanium.veiled.block;

import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class MountedDeviceEntity extends Display.BlockDisplay {
    private static final EntityDataAccessor<Integer> FACE = SynchedEntityData.defineId(
        MountedDeviceEntity.class, EntityDataSerializers.INT);

    public MountedDeviceEntity(EntityType<?> type, Level level) {
        super(type, level);
        blocksBuilding = true;
    }

    public static MountedDeviceEntity create(ServerLevel level, Vec3 mount, Direction face) {
        var entity = new MountedDeviceEntity(VeiledBlocks.MOUNTED_DEVICE, level);
        entity.getEntityData().set(FACE, face.get3DDataValue());
        entity.setPos(mount);
        entity.setBlockState(VeiledBlocks.BUG.defaultBlockState());
        entity.setTransformation(MountedDeviceModel.forFace(face).transformation());
        return entity;
    }

    public static List<AABB> boxes(Vec3 mount, Direction face) {
        return MountedDeviceModel.forFace(face).boxes().stream().map(box -> box.move(mount)).toList();
    }

    private Direction face() {
        return Direction.from3DDataValue(getEntityData().get(FACE));
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(FACE, Direction.UP.get3DDataValue());
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (FACE.equals(key)) setBoundingBox(makeBoundingBox(position()));
    }

    @Override
    protected AABB makeBoundingBox(Vec3 position) {
        return MountedDeviceModel.forFace(face()).bounds().move(position);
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
