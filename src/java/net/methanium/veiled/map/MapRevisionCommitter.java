package net.methanium.veiled.map;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.world.WorldHost;

public final class MapRevisionCommitter {
    private final WorldHost worlds;
    private final MapSaveTransactionStore transactions;
    private final net.methanium.veiled.acoustic.AcousticArtifactStore acoustics;

    public MapRevisionCommitter(WorldHost worlds, net.methanium.veiled.acoustic.AcousticArtifactStore acoustics,
            MapSaveTransactionStore transactions) {
        this.worlds = worlds;
        this.acoustics = java.util.Objects.requireNonNull(acoustics);
        this.transactions = transactions;
    }

    public void commitDraft(RuntimeMap runtime, MapDefinition definition, Runnable mapCommit) {
        commit(MapSaveTransaction.SaveKind.DRAFT, runtime, definition, null, mapCommit);
    }

    public void commitPublished(RuntimeMap runtime, MapDefinition definition,
            net.methanium.veiled.acoustic.AcousticTopology topology, Runnable mapCommit) {
        java.util.Objects.requireNonNull(topology);
        commit(MapSaveTransaction.SaveKind.PUBLISHED, runtime, definition, topology, mapCommit);
    }

    private void commit(MapSaveTransaction.SaveKind kind, RuntimeMap runtime, MapDefinition definition,
            net.methanium.veiled.acoustic.AcousticTopology topology, Runnable mapCommit) {
        if (transactions.loadAll().stream().anyMatch(value -> value.mapId().equals(definition.id()))) {
            throw new IllegalStateException("Map has an unresolved save transaction: " + definition.id());
        }
        MapSaveTransaction transaction = new MapSaveTransaction(definition.id(), definition.worldTemplateId(),
            definition.revision(), definition, kind, MapSaveTransaction.Stage.PREPARED);
        transactions.write(transaction);

        // A failed publication may have reached its final directory. Recovery inspects the filesystem.
        worlds.publishEditorWorld(runtime, definition);
        transactions.write(transaction.withStage(MapSaveTransaction.Stage.TEMPLATE_PUBLISHED));
        if (kind == MapSaveTransaction.SaveKind.PUBLISHED) {
            acoustics.save(definition.worldTemplateId(), definition.revision(), topology);
            transactions.write(transaction.withStage(MapSaveTransaction.Stage.ACOUSTICS_PUBLISHED));
        }
        // Once the map write begins, only recovery may decide which artifact won the race.
        mapCommit.run();
        if (kind == MapSaveTransaction.SaveKind.PUBLISHED) worlds.publishCompiledAcoustics(definition, topology);
        try {
            transactions.delete(definition.id());
        } catch (RuntimeException cleanup) {
            Veiled.LOGGER.error("Map {} was committed but its completed save transaction could not be removed",
                definition.id(), cleanup);
        }
    }
}
