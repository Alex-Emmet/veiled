package net.methanium.veiled.map;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.world.WorldHost;

public final class MapRevisionCommitter {
    private final WorldHost worlds;
    private final MapSaveTransactionStore transactions;

    public MapRevisionCommitter(WorldHost worlds, MapSaveTransactionStore transactions) {
        this.worlds = worlds;
        this.transactions = transactions;
    }

    public void commit(RuntimeMap runtime, MapDefinition definition, Runnable mapCommit) {
        if (transactions.loadAll().stream().anyMatch(value -> value.mapId().equals(definition.id()))) {
            throw new IllegalStateException("Map has an unresolved save transaction: " + definition.id());
        }
        MapSaveTransaction transaction = new MapSaveTransaction(definition.id(), definition.worldTemplateId(),
            definition.revision(), definition, MapSaveTransaction.Stage.PREPARED);
        transactions.write(transaction);

        // A failed publication may have reached its final directory. Recovery inspects the filesystem.
        worlds.publishEditorWorld(runtime, definition);
        transactions.write(transaction.withStage(MapSaveTransaction.Stage.TEMPLATE_PUBLISHED));
        // Once the map write begins, only recovery may decide which artifact won the race.
        mapCommit.run();
        try {
            transactions.delete(definition.id());
        } catch (RuntimeException cleanup) {
            Veiled.LOGGER.error("Map {} was committed but its completed save transaction could not be removed",
                definition.id(), cleanup);
        }
    }
}
