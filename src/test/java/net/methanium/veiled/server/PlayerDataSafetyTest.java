package net.methanium.veiled.server;

import net.methanium.veiled.server.connection.*;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import net.minecraft.nbt.StringTag;

import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtAccounter;
import net.methanium.veiled.map.model.position.PositionRegion;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;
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
    void anchorProducesPermanentSavedPosition() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var anchor = new PlayerPersistenceAnchor(Level.OVERWORLD,
            new PositionRegion(5.5, 80, 7.5, 90, 0, 1));

        ServerPlayer.SavedPosition saved = anchor.savedPosition();

        assertEquals(Level.OVERWORLD, saved.dimension().orElseThrow());
        assertEquals(new Vec3(5.5, 80, 7.5), saved.position().orElseThrow());
        assertEquals(new Vec2(90, 0), saved.rotation().orElseThrow());
    }

    @Test
    void repairsCompressedPlayerDataWithoutLosingOtherFields(@TempDir Path directory) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        CompoundTag original = new CompoundTag();
        original.putString("VeiledTestSentinel", "keep-me");
        original.store(ServerPlayer.SavedPosition.MAP_CODEC, NbtOps.INSTANCE, new ServerPlayer.SavedPosition(
            Optional.of(ResourceKey.create(Registries.DIMENSION, Identifier.parse("veiled:runtime/old"))),
            Optional.of(new Vec3(10, 70, 20)), Optional.of(new Vec2(15, 5))));
        Path file = directory.resolve("player.dat");
        NbtIo.writeCompressed(original, file);
        var anchor = new PlayerPersistenceAnchor(Level.OVERWORLD,
            new PositionRegion(5.5, 80, 7.5, 90, 0, 1));

        PlayerDataSafety.rewriteToAnchor(file, anchor);

        CompoundTag repaired = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
        assertEquals("keep-me", repaired.getString("VeiledTestSentinel").orElseThrow());
        assertEquals(Level.OVERWORLD, repaired.read(ServerPlayer.SavedPosition.MAP_CODEC)
            .orElseThrow().dimension().orElseThrow());
        assertTrue(Files.exists(directory.resolve("player.dat.pre-veiled-repair")));
        CompoundTag backup = NbtIo.readCompressed(directory.resolve("player.dat.pre-veiled-repair"),
            NbtAccounter.unlimitedHeap());
        assertTrue(PlayerDataSafety.pointsAtRuntime(backup));
    }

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

    @Test
    void detectsStaleDimensionEvenWithMalformedPosition() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        CompoundTag tag = new CompoundTag();
        tag.put("Dimension", StringTag.valueOf("veiled:runtime/match_test"));
        tag.put("Pos", StringTag.valueOf("broken"));
        tag.put("custom", StringTag.valueOf("keep"));
        assertTrue(PlayerDataSafety.pointsAtRuntime(tag));
        assertFalse(PlayerDataSafety.pointsAtRuntime(new CompoundTag()));
    }
}
