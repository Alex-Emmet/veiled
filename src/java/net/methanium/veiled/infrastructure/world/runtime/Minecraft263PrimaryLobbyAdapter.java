package net.methanium.veiled.infrastructure.world.runtime;

import net.methanium.veiled.server.lobby.bootstrap.InstalledLobby;
import net.methanium.veiled.server.lobby.bootstrap.PreparedPrimaryLobbyInstallation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.storage.LevelData;

public final class Minecraft263PrimaryLobbyAdapter {
    private Minecraft263PrimaryLobbyAdapter() {}

    public static void validateBeforeOpen(MinecraftServer server, PreparedPrimaryLobbyInstallation staged) {
        var stem = server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM).getValue(LevelStem.OVERWORLD);
        var bounds = staged.release().definition().verticalBounds();
        var spawn = staged.release().definition().daySpawn();
        if (!LevelStem.OVERWORLD.identifier().toString().equals(staged.stemSourceId()) || stem == null
                || !stem.type().is(BuiltinDimensionTypes.OVERWORLD) || server.getWorldData().isDebugWorld()
                || !(stem.generator() instanceof NoiseBasedChunkGenerator generator)
                || !generator.stable(NoiseGeneratorSettings.OVERWORLD)
                || !(generator.getBiomeSource() instanceof MultiNoiseBiomeSource biomes)
                || !biomes.stable(MultiNoiseBiomeSourceParameterLists.OVERWORLD)) {
            throw new IllegalStateException("Primary lobby requires the vanilla Overworld generation preset and datapack");
        }
        var type = stem.type().value();
        if (type.minY() != -64 || type.height() != 384 || type.logicalHeight() != 384
                || type.hasCeiling() || !type.hasSkyLight() || type.hasFixedTime() || type.coordinateScale() != 1.0
                || bounds.minY() < type.minY() || bounds.maxY() >= type.minY() + type.height()
                || !bounds.contains(spawn)) {
            throw new IllegalStateException("Lobby height or dimension properties do not match the primary Overworld");
        }
    }

    public static void validateGenerationResources(ResourceManager resources) {
        for (String directory : java.util.List.of("dimension", "dimension_type", "worldgen", "tags/worldgen")) {
            var stacks = resources.listResourceStacks(directory, id -> id.getNamespace().equals("minecraft")
                && id.getPath().endsWith(".json"));
            for (var entry : stacks.entrySet()) {
                if (entry.getValue().stream().anyMatch(resource -> !resource.sourcePackId().equals("vanilla"))) {
                    throw new IllegalStateException("Primary lobby cannot verify custom world generation resource " + entry.getKey());
                }
            }
        }
    }

    public static void initializeBeforeLevelsOpen(MinecraftServer server, InstalledLobby installed) {
        var spawn = installed.release().definition().daySpawn();
        var data = server.getWorldData().overworldData();
        data.setSpawn(LevelData.RespawnData.of(Level.OVERWORLD,
            BlockPos.containing(spawn.x(), spawn.y(), spawn.z()), spawn.yaw(), spawn.pitch()));
        // Vanilla skips initial spawn discovery and bonus chest generation for initialized saves.
        data.setInitialized(true);
    }

    public static void initializeBeforeAdmission(MinecraftServer server) {
        var rules = server.overworld().getGameRules();
        rules.set(GameRules.RESPAWN_RADIUS, 0, server);
        rules.set(GameRules.SPAWN_MOBS, false, server);
        rules.set(GameRules.SPAWN_MONSTERS, false, server);
        rules.set(GameRules.SPAWN_PATROLS, false, server);
        rules.set(GameRules.SPAWN_PHANTOMS, false, server);
        rules.set(GameRules.SPAWN_WANDERING_TRADERS, false, server);
        rules.set(GameRules.ADVANCE_WEATHER, false, server);
        server.overworld().resetWeatherCycle();
    }
}
