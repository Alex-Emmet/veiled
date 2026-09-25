package net.methanium.veiled.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class PlayerDataSafetyTest {
    @Test
    void detectsOnlyVeiledRuntimeSavedPositions() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        CompoundTag runtime = new CompoundTag();
        runtime.store(ServerPlayer.SavedPosition.MAP_CODEC, NbtOps.INSTANCE, new ServerPlayer.SavedPosition(
            Optional.of(ResourceKey.create(Registries.DIMENSION, Identifier.parse("veiled:runtime/test"))),
            Optional.of(new Vec3(10, 70, 20)), Optional.of(new Vec2(0, 0))));
        assertTrue(PlayerDataSafety.pointsAtRuntime(runtime));

        CompoundTag permanent = new CompoundTag();
        permanent.store(ServerPlayer.SavedPosition.MAP_CODEC, NbtOps.INSTANCE, new ServerPlayer.SavedPosition(
            Optional.of(Level.OVERWORLD), Optional.of(new Vec3(10, 70, 20)), Optional.of(new Vec2(0, 0))));
        assertFalse(PlayerDataSafety.pointsAtRuntime(permanent));
    }
}
