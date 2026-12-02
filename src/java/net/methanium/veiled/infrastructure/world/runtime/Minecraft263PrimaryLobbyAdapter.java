package net.methanium.veiled.infrastructure.world.runtime;

import java.util.List;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.server.lobby.PrimaryLobbyHostContract;
import net.methanium.veiled.server.lobby.bootstrap.InstalledLobby;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;

public final class Minecraft263PrimaryLobbyAdapter {
    private Minecraft263PrimaryLobbyAdapter() {}

    public static final String CONTRACT = "minecraft263-primary-overworld-v1";

    public static PrimaryLobbyHostContract captureHostContract(MinecraftServer server) {
        if (!server.isSameThread()) {
            throw new IllegalStateException("Capture primary lobby compatibility on the server thread");
        }

        if (server.getWorldData().isDebugWorld()) {
            throw new IllegalStateException("Minecraft debug worlds do not display saved lobby terrain");
        }
        var stem = server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM).getValue(LevelStem.OVERWORLD);
        if (stem == null) {
            throw new IllegalStateException("Primary lobby requires an Overworld dimension");
        }

        var type = stem.type().value();
        return overworldContract(type.minY(), type.height());
    }

    public static PrimaryLobbyHostContract releaseTargetContract() {
        return overworldContract(DimensionType.MIN_Y, DimensionType.Y_SIZE);
    }

    private static PrimaryLobbyHostContract overworldContract(int minY, int height) {
        String stem = LevelStem.OVERWORLD.identifier().toString();
        return new PrimaryLobbyHostContract(CONTRACT, HostCompatibility.current(List.of(stem)), stem, minY, height);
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
