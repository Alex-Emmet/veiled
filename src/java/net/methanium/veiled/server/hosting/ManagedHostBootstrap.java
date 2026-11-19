package net.methanium.veiled.server.hosting;

import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.io.IOException;
import java.nio.file.*;
import java.util.Properties;
import net.methanium.veiled.hosting.catalogue.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;

public final class ManagedHostBootstrap {
    public static final net.methanium.veiled.map.model.position.PositionRegion ANCHOR = new net.methanium.veiled.map.model.position.PositionRegion(.5, 100, .5, 0, 0, 1);
    private ManagedHostBootstrap() {}
    public static void prepare(MinecraftServer server, HostedServerContext context) {
        try {
            MapRelease release = VersionedCatalogueJson.decodeRelease(StrictJson.read(context.storage().installedPackages()
                .resolveSibling(context.storage().installedPackages().getFileName() + "-receipts")
                .resolve(context.selectedMap().archiveSha256() + ".json"), 128 * 1024));
            for (String stem : release.compatibility().requiredStemIds()) {
                if (!server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM).containsKey(Identifier.parse(stem))) {
                    throw new IllegalStateException("Required map stem is missing: " + stem);
                }
            }
            Path config = context.storage().profileRoot().resolve("world.properties");
            if (!Files.exists(config)) {
                var values = new Properties();
                values.setProperty("lobbyLevelId", "minecraft:overworld");
                values.setProperty("lobbyX", "0.5"); values.setProperty("lobbyY", "100"); values.setProperty("lobbyZ", "0.5");
                Files.createDirectories(config.getParent());
                try (var writer = Files.newBufferedWriter(config, StandardOpenOption.CREATE_NEW)) { values.store(writer, "Managed Veiled waiting area"); }
            }
            var level = server.overworld();
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                level.setBlockAndUpdate(new BlockPos(x, 99, z), Blocks.SMOOTH_STONE.defaultBlockState());
                for (int y = 100; y <= 102; y++) level.setBlockAndUpdate(new BlockPos(x,y,z), Blocks.AIR.defaultBlockState());
            }
        } catch (IOException failure) { throw new IllegalStateException("Managed lobby could not be prepared", failure); }
    }
}
