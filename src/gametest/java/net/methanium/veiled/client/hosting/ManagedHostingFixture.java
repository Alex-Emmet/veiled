package net.methanium.veiled.client.hosting;

import net.methanium.veiled.hosting.catalogue.archive.PackageArchive;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.persistence.PanoramaStore;
import net.methanium.veiled.map.runtime.RuntimeMap;

import net.methanium.veiled.infrastructure.world.preparation.MinecraftWorldHost;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftServerLevelLifecycle;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;

import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey;

import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;

import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.map.packageio.*;
import net.methanium.veiled.infrastructure.world.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;

final class ManagedHostingFixture {
    private static final java.util.Map<MinecraftServer, MinecraftWorldHost> TICKING = new java.util.concurrent.ConcurrentHashMap<>();
    static {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var host = TICKING.get(server);
            if (host != null) host.tick();
        });
    }
    private final String id = "managed_" + UUID.randomUUID().toString().replace("-", "");
    private final Path root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest").resolve(id);
    private final Path worlds = root.resolve("worlds");
    private final Path maps = root.resolve("maps");
    private final AcousticArtifactStore artifacts = new AcousticArtifactStore(worlds.resolve("acoustics"));
    private final MapSaveTransactionStore transactions = new MapSaveTransactionStore(root.resolve("transactions"));
    private final net.methanium.veiled.map.persistence.MapStorageCoordinator storage = new net.methanium.veiled.map.persistence.MapStorageCoordinator();
    private MinecraftWorldHost host;
    private MinecraftServer server;
    private RuntimeMap editor;

    CompletableFuture<Void> publish(MinecraftServer server) {
        this.server = server;
        var templates = new WorldTemplateStore(worlds.resolve("templates"));
        var backend = new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server), templates, root.resolve("runtime"));
        host = new MinecraftWorldHost(server, backend,
            new VeiledWorldConfig("minecraft:overworld", new PositionRegion(.5, 80, .5, 0, 0, 1), "minecraft:overworld"), artifacts);
        if (TICKING.putIfAbsent(server, host) != null) throw new IllegalStateException("Fixture host already ticking");
        return host.createNewEditorWorldAsync(id, UUID.randomUUID(), 3).thenCompose(created -> {
            editor = created;
            return host.prepareEditorWorld(created).thenCompose(ignored -> {
                var spawn = host.finishNewEditorWorld(created);
                var origin = BlockPos.containing(spawn.x(), spawn.y(), spawn.z());
                for (var pos : BlockPos.betweenClosed(origin.offset(-4, -1, -4), origin.offset(4, 5, 4))) {
                    created.level().setBlockAndUpdate(pos, pos.getY() == origin.getY() - 1
                        ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
                }
                var publicSpawn = new PositionRegion(spawn.x() - 2, spawn.y(), spawn.z(), 0, 0, .25);
                var house = new PositionRegion(spawn.x() + 2, spawn.y(), spawn.z(), 0, 0, .25);
                var houseOrigin = BlockPos.containing(house.x(), house.y(), house.z());
                for (var pos : BlockPos.betweenClosed(houseOrigin.offset(-1, -1, -1), houseOrigin.offset(1, 2, 1)))
                    created.level().setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
                created.level().setBlockAndUpdate(houseOrigin, Blocks.AIR.defaultBlockState());
                created.level().setBlockAndUpdate(houseOrigin.above(), Blocks.AIR.defaultBlockState());
                var door = Blocks.OAK_DOOR.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.FACING,
                    net.minecraft.core.Direction.WEST);
                created.level().setBlock(houseOrigin.west(), door, 18);
                created.level().setBlock(houseOrigin.west().above(), door.setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                    net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER), 18);
                var seat = new PositionRegion(spawn.x(), spawn.y(), spawn.z(), 0, 0, .25);
                var meeting = new PositionRegion(spawn.x(), spawn.y(), spawn.z(), 0, 0, 1);
                var draft = MapDraft.from(new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
                    new CircularPlayArea(spawn.x(), spawn.z(), 3),
                    new VerticalPlayBounds((int) Math.floor(spawn.y()) - 3, (int) Math.floor(spawn.y()) + 5),
                    publicSpawn, List.of(new PlayerSlot(house, seat)), List.of(seat), GameConfigs.standard(), 1, meeting));
                var roadStart = new PathPoint(new UUID(0, 1), publicSpawn.x(), publicSpawn.y(), publicSpawn.z());
                var roadEnd = new PathPoint(new UUID(0, 2), seat.x(), seat.y(), seat.z());
                draft.setPaths(new PathNetworkDefinition(List.of(roadStart, roadEnd),
                    List.of(new PathLink(new UUID(0, 3), roadStart.id(), roadEnd.id(), PathLink.Direction.BOTH))));
                var map = draft.build(1);
                return host.compileEditorAcoustics(created, map, AcousticCompilationKey.publication(created.runtimeId(), 0, 0))
                    .thenCompose(topology -> {
                        if (!topology.hasNavigationOutput()) throw new AssertionError("Publication omitted navigation");
                        var committer = new MapRevisionCommitter(host, artifacts, transactions, storage, server,
                            (reservation, mapId) -> CompletableFuture.completedFuture(false),
                            net.methanium.veiled.map.publication.PublicationFaultInjector.NONE);
                        return committer.commitPublishedAsync(created, map, topology, testMetadata(map, () -> {
                            try { new MapStore(maps).save(map); }
                            catch (java.io.IOException failure) { throw new UncheckedIOException(failure); }
                        })).thenAccept(MapRevisionCommitter::requireComplete);
                    });
            });
        });
    }

    MapRelease install() throws java.io.IOException {
        var map = new MapStore(maps).loadAll().current().stream().filter(value -> value.id().equals(id)).findFirst().orElseThrow();
        var compatibility = HostCompatibility.current(List.of("minecraft:overworld"));
        var config = new PackageExportConfiguration(root.resolve("exports"), compatibility.veiledBuildFingerprint(),
            compatibility.registryProfileFingerprint(), true);
        var output = MapPackageExporter.export(map, maps, worlds, new PanoramaStore(root.resolve("panoramas")), transactions,
            config, compatibility.minecraftVersion(), () -> false);
        var release = VersionedCatalogueJson.decodeRelease(StrictJson.read(output.resolve("release.json"), 128 * 1024));
        var expected = HostCompatibility.current(release.compatibility().requiredStemIds());
        Files.createDirectories(PrivateHosting.packageRoot());
        var staging = Files.createTempDirectory(PrivateHosting.packageRoot(), ".gametest-");
        try {
            PackageArchive.extract(output.resolve(PackageArchive.filename(release)), staging, release, PackageLimits.DEFAULT, () -> false);
            PrivateHosting.packages().commit(staging, release, expected);
        } finally { FileTreeOps.deleteTree(staging); }
        return release;
    }

    void close() {
        storage.close();
        TICKING.remove(server, host);
        if (host != null) {
            if (editor != null) host.release(editor);
            host.shutdown();
        }
    }

    private static net.methanium.veiled.map.persistence.MapRevisionCommitter.MetadataCommit testMetadata(
            net.methanium.veiled.map.model.MapDefinition definition, Runnable commit) {
        return new net.methanium.veiled.map.persistence.MapRevisionCommitter.MetadataCommit(
            () -> {}, () -> { commit.run(); return new net.methanium.veiled.map.persistence.MapRepository.PersistedDefinition(definition, false); }, ignored -> {});
    }
}
