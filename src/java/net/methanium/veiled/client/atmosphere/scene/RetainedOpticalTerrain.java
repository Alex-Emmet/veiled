package net.methanium.veiled.client.atmosphere.scene;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainTile.Tile;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;

final class RetainedOpticalTerrain {
    private final int capacity;
    private final Long2ObjectLinkedOpenHashMap<Tile> tiles = new Long2ObjectLinkedOpenHashMap<>();
    private final BakedCubeFaces faces;
    private long restorations;

    RetainedOpticalTerrain(BakedCubeFaces faces, int capacity) {
        this.faces = faces;
        this.capacity = capacity;
    }

    void retain(long key, Tile tile) {
        // The uploaded tile keeps its existing leases until its validity pixels are cleared.
        if (tile.resident().needsModelSlot()) return;
        if (tiles.size() == capacity) release(tiles.removeFirst());
        for (int model : tile.resident().models()) faces.pin(model);
        tiles.put(key, tile);
    }

    Tile take(ClientLevel level, long key) {
        var tile = tiles.remove(key);
        if (tile == null) return null;
        if (!tile.resident().stillCurrent(level, key)) {
            release(tile);
            return null;
        }
        restorations++;
        return tile;
    }

    void releaseForCapture() {
        while (!tiles.isEmpty() && !faces.rowAvailable()) release(tiles.removeFirst());
    }

    void invalidate(long key) {
        var tile = tiles.remove(key);
        if (tile != null) release(tile);
    }

    void invalidateChunk(int x, int z) {
        for (var it = tiles.long2ObjectEntrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            long key = entry.getLongKey();
            if (Math.abs(SectionPos.x(key) - x) <= 1 && Math.abs(SectionPos.z(key) - z) <= 1) {
                release(entry.getValue());
                it.remove();
            }
        }
    }

    void clear() {
        tiles.values().forEach(this::release);
        tiles.clear();
        restorations = 0;
    }

    long restorations() { return restorations; }

    String status() { return "retained=" + tiles.size() + " restored=" + restorations; }

    private void release(Tile tile) {
        for (int model : tile.resident().models()) faces.release(model);
    }
}
