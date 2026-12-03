package net.methanium.veiled.server.runtime;

import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.PanoramaStore;
import net.methanium.veiled.map.packageio.MapPackageExporter;
import net.methanium.veiled.map.packageio.PackageExportConfiguration;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.minecraft.server.MinecraftServer;

public final class MapPackageExportService {
    private final MinecraftServer server;
    private final MapRepository maps;
    private final Path sourceMaps;
    private final Path sourceWorlds;
    private final PanoramaStore panoramas;
    private final MapSaveTransactionStore transactions;
    private final BooleanSupplier installedSources;
    private final BooleanSupplier stopping;
    private final WorldIoExecutor worker = new WorldIoExecutor("Veiled-Package-Export", 1);
    private boolean inProgress;
    private CompletableFuture<Void> storageFinished = CompletableFuture.completedFuture(null);
    private CompletableFuture<Void> shutdown;

    public MapPackageExportService(MinecraftServer server, MapRepository maps, Path sourceMaps, Path sourceWorlds,
            PanoramaStore panoramas, MapSaveTransactionStore transactions, BooleanSupplier installedSources,
            BooleanSupplier stopping) {
        this.server = server;
        this.maps = maps;
        this.sourceMaps = sourceMaps;
        this.sourceWorlds = sourceWorlds;
        this.panoramas = panoramas;
        this.transactions = transactions;
        this.installedSources = installedSources;
        this.stopping = stopping;
    }

    public boolean inProgress() { return inProgress; }

    public void requireIdle() {
        if (inProgress) throw new IllegalStateException("Map publication is leased for export");
    }

    public CompletableFuture<Path> export(String id, BooleanSupplier canReloadMaps) {
        java.util.Objects.requireNonNull(canReloadMaps);
        if (installedSources.getAsBoolean()) throw new IllegalStateException("Installed packages cannot be edited or deleted");
        requireIdle();
        if (server.getPackRepository().getSelectedIds().stream().anyMatch(pack -> pack.startsWith("file/"))) {
            throw new IllegalStateException("Publish with the managed host's built-in datapacks, not world-local datapacks");
        }
        if (shutdown != null || stopping.getAsBoolean() || !canReloadMaps.getAsBoolean())
            throw new IllegalStateException("Close map editors and previews before exporting");
        var source = maps.pathSourceHead(id).orElse(null);
        var publications = source == null ? null : maps.publications().orElseThrow();
        var selected = source == null ? null : maps.sourcePublication(id).orElseThrow(
            () -> new IllegalStateException("Map has no selected immutable publication")).operationId();
        var definition = publications == null ? maps.require(id) : null;
        var configPath = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("veiled/package-export.properties");
        String minecraftVersion = net.minecraft.SharedConstants.getCurrentVersion().name();
        var staging = new MapPackageExporter.StagingCleanup();
        inProgress = true;
        var work = worker.submit(() -> {
            var config = PackageExportConfiguration.load(configPath);
            BooleanSupplier cancelled = () -> stopping.getAsBoolean() || Thread.currentThread().isInterrupted();
            if (publications != null) {
                return MapPackageExporter.exportPublication(id, source.mapId(), selected, publications, maps::pinPathSource, panoramas, config,
                    minecraftVersion, cancelled, staging);
            }
            return MapPackageExporter.export(definition, sourceMaps, sourceWorlds, panoramas, transactions, config,
                minecraftVersion, cancelled, staging);
        });
        storageFinished = work.workerFinished().thenCompose(ignored -> staging.pending()
            ? DetachedStorageDrain.releaseAfterRetrying("package export staging", CompletableFuture.completedFuture(null), staging).settled()
            : CompletableFuture.completedFuture(null));
        return storageFinished.thenCompose(ignored -> work.completion()).whenComplete((result, failure) -> {
            if (!stopping.getAsBoolean()) server.execute(() -> inProgress = false);
        });
    }

    public CompletableFuture<Void> terminate() {
        if (!server.isSameThread()) throw new IllegalStateException("Export shutdown requires the server thread");
        if (shutdown == null) shutdown = CompletableFuture.allOf(worker.terminate(), storageFinished);
        return shutdown.copy();
    }
}
