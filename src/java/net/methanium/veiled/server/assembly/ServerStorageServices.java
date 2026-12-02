package net.methanium.veiled.server.assembly;

import net.methanium.veiled.server.lifecycle.ShutdownDeadline;

import net.methanium.veiled.server.setup.*;

import java.nio.file.Path;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftServerLevelLifecycle;
import net.methanium.veiled.infrastructure.world.preparation.MinecraftWorldHost;
import net.methanium.veiled.infrastructure.world.WorldConfigStore;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.persistence.MapDeletionTransactionStore;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.server.hosting.HostedServerContext;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyBootstrap;
import net.minecraft.server.MinecraftServer;

public final class ServerStorageServices {
    private ServerStorageServices() {}

    public record Paths(Path gameDir, Path configDir, Path storageRoot, Path mapsDir, Path transactionsDir,
            Path worldRoot, Path worldConfigPath, Path runtimeDir, Path panoramaUploadDir) {
        public Path standalonePathSourceDirectory() {
            return mapsDir.getParent().resolve("path-source");
        }

        public void log() {
            net.methanium.veiled.Veiled.LOGGER.info("Veiled game directory: {}", gameDir);
            if (storageRoot != null) net.methanium.veiled.Veiled.LOGGER.info("Veiled persistent storage override: {}", storageRoot);
            net.methanium.veiled.Veiled.LOGGER.info("Veiled map metadata: {}", mapsDir);
            net.methanium.veiled.Veiled.LOGGER.info("Veiled world templates: {}", worldRoot.resolve("templates"));
            net.methanium.veiled.Veiled.LOGGER.info("Veiled transaction directory: {}", transactionsDir);
        }
    }

    public static Paths paths(HostedServerContext context) {
        var fabric = net.fabricmc.loader.api.FabricLoader.getInstance();
        Path gameDir = fabric.getGameDir().toAbsolutePath().normalize();
        Path configDir = fabric.getConfigDir().toAbsolutePath().normalize();
        return paths(context, gameDir, configDir);
    }

    public static Paths standalonePaths(Path workingDirectory) {
        Path gameDir = workingDirectory.toAbsolutePath().normalize();
        return paths(null, gameDir, gameDir.resolve("config"));
    }

    private static Paths paths(HostedServerContext context, Path gameDir, Path configDir) {
        String configuredStorage = System.getProperty("veiled.storageRoot");
        Path storageRoot = configuredStorage == null || configuredStorage.isBlank()
            ? null : Path.of(configuredStorage).toAbsolutePath().normalize();
        Path mapsDir = storageRoot == null ? configDir.resolve("veiled/maps") : storageRoot.resolve("maps");
        Path transactionsDir = storageRoot == null ? configDir.resolve("veiled/map-transactions") : storageRoot.resolve("map-transactions");
        Path worldRoot = storageRoot == null ? gameDir.resolve("veiled-worlds") : storageRoot.resolve("worlds");
        if (context != null) {
            mapsDir = context.source().root().resolve("payload/maps");
            worldRoot = context.source().root().resolve("payload/worlds");
            transactionsDir = context.storage().transactions();
        }
        Path worldConfig = context == null ? configDir.resolve("veiled/world.properties") : context.storage().profileRoot().resolve("world.properties");
        Path runtime = context == null ? worldRoot.resolve("runtime") : context.storage().runtimeWorlds();
        Path uploads = (context == null ? (storageRoot == null ? gameDir : storageRoot) : context.storage().profileRoot())
            .resolve("media/panorama-uploads");
        return new Paths(gameDir, configDir, storageRoot, mapsDir, transactionsDir, worldRoot, worldConfig, runtime, uploads);
    }

    public static WaitingRosterStore rosterStore(HostedServerContext context) {
        return context == null ? WaitingRosterStore.defaultStore() : new WaitingRosterStore(context.storage().profileRoot().resolve("roster.json"));
    }

    public static MapRepository maps(Paths paths, boolean hosted, PathSourceStorage pathSource) {
        var validation = new MapValidationService();
        return new MapRepository(hosted ? MapStore.readOnly(paths.mapsDir(), validation) : new MapStore(paths.mapsDir(), validation),
            validation, pathSource, !hosted);
    }

    public record WorldStores(WorldTemplateStore templates, AcousticArtifactStore acoustics,
            MapSaveTransactionStore saves) {}

    public static WorldStores worldStores(Paths paths, boolean hosted) {
        var templates = hosted ? WorldTemplateStore.readOnly(paths.worldRoot().resolve("templates"))
            : new WorldTemplateStore(paths.worldRoot().resolve("templates"));
        var acoustics = hosted ? AcousticArtifactStore.readOnly(paths.worldRoot().resolve("acoustics"))
            : new AcousticArtifactStore(paths.worldRoot().resolve("acoustics"));
        var saves = hosted ? new MapSaveTransactionStore(paths.transactionsDir())
            : new MapSaveTransactionStore(paths.transactionsDir(), paths.mapsDir(),
                paths.worldRoot().resolve("templates"), paths.worldRoot().resolve("acoustics"));
        return new WorldStores(templates, acoustics, saves);
    }

    public static MapDeletionTransactionStore deletionTransactions(Paths paths) {
        return new MapDeletionTransactionStore(paths.transactionsDir().resolve("deletions"));
    }

    public static net.methanium.veiled.infrastructure.world.VeiledWorldConfig worldConfig(MinecraftServer server, Paths paths) {
        var bootstrap = PrimaryLobbyBootstrap.find(server);
        return WorldConfigStore.load(paths.worldConfigPath(), server.overworld(),
            bootstrap == null ? null : bootstrap.installed().release().definition().daySpawn());
    }

    public static MinecraftWorldHost worldHost(MinecraftServer server, Paths paths, WorldStores stores,
            net.methanium.veiled.infrastructure.world.VeiledWorldConfig config,
            net.methanium.veiled.server.assembly.AssemblyRollback rollback) {
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server),
            stores.templates(), paths.runtimeDir());
        var transferred = new java.util.concurrent.atomic.AtomicBoolean();
        rollback.own("dynamic world backend", () -> transferred.get() || backend.finishShutdown(
            new ShutdownDeadline(System.nanoTime(), System::nanoTime)).isSettled());
        var bootstrap = PrimaryLobbyBootstrap.find(server);
        var host = bootstrap == null ? new MinecraftWorldHost(server, backend, config, stores.acoustics())
            : new MinecraftWorldHost(server, backend, config, stores.acoustics(), bootstrap.installed(), bootstrap.pins());
        rollback.own("world host", () -> host.finishShutdown(
            new ShutdownDeadline(System.nanoTime(), System::nanoTime)).isSettled());
        transferred.set(true);
        return host;
    }
}
