package net.methanium.veiled.client.atmosphere.scene;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.LightLayer;

final class OpticalTileChanges {
    record Geometry(ClientLevel level, int epoch, long section, long slot, long revision) {}

    record LightRevision(long block, long sky) {
        private static final LightRevision INITIAL = new LightRevision(0, 0);

        LightRevision changed(LightLayer layer) {
            return layer == LightLayer.BLOCK
                ? new LightRevision(Math.incrementExact(block), sky)
                : new LightRevision(block, Math.incrementExact(sky));
        }
    }

    private final Long2ObjectOpenHashMap<Geometry> slots = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<LightRevision> lights = new Long2ObjectOpenHashMap<>();
    private final LongLinkedOpenHashSet dirtyLights = new LongLinkedOpenHashSet();
    private long revision;

    Geometry claim(ClientLevel level, int epoch, long section, long slot) {
        var current = slots.get(slot);
        if (current != null && current.section() != section) {
            throw new IllegalStateException("Overlapping optical terrain slot");
        }
        var geometry = new Geometry(level, epoch, section, slot, revision = Math.incrementExact(revision));
        slots.put(slot, geometry);
        return geometry;
    }

    Geometry geometry(long section, long slot) {
        var current = slots.get(slot);
        return current != null && current.section() == section ? current : null;
    }

    boolean current(Geometry geometry, ClientLevel level, int epoch) {
        return geometry.level() == level && geometry.epoch() == epoch && slots.get(geometry.slot()) == geometry;
    }

    void forget(long section, long slot) {
        var current = slots.get(slot);
        if (current != null && current.section() == section) slots.remove(slot);
        lights.remove(section);
        dirtyLights.remove(section);
    }

    void lightChanged(long section, LightLayer layer) {
        lights.put(section, lightRevision(section).changed(layer));
        dirtyLights.add(section);
    }

    LightRevision lightRevision(long section) {
        return lights.getOrDefault(section, LightRevision.INITIAL);
    }

    void lightsPublished(long section, LightRevision published) {
        if (published.equals(lightRevision(section))) dirtyLights.remove(section);
    }

    long nextLightUpdate() { return dirtyLights.firstLong(); }

    long[] lightUpdates() { return dirtyLights.toLongArray(); }

    boolean hasLightUpdates() { return !dirtyLights.isEmpty(); }

    int pendingLightUpdates() { return dirtyLights.size(); }

    void clear() {
        slots.clear();
        lights.clear();
        dirtyLights.clear();
        revision = 0;
    }
}
