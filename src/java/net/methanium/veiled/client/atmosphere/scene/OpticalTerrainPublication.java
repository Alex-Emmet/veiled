package net.methanium.veiled.client.atmosphere.scene;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainTile.Tile;
import net.methanium.veiled.client.atmosphere.scene.OpticalTileChanges.Geometry;
import net.methanium.veiled.client.atmosphere.scene.OpticalTileChanges.LightRevision;
import net.methanium.veiled.client.atmosphere.scene.model.OpticalModelLeases;
import net.minecraft.client.multiplayer.ClientLevel;

// Staged candidates own their capture leases, committed tiles own GPU-visible leases, and retired tiles keep theirs until a clear.
final class OpticalTerrainPublication {
    record StagedTile(Geometry geometry, Tile tile) {}

    record CommittedTile(Geometry geometry, Tile tile, LightRevision lightRevision) {}

    record PublicationResult(boolean safetyInvalidationsComplete, boolean geometryChanged, boolean lightChanged,
            boolean deferred) {
        static final PublicationResult IDLE = new PublicationResult(true, false, false, false);

        boolean changed() {
            return geometryChanged || lightChanged;
        }
    }

    private record Retired(long section, Tile tile) {}

    private final OpticalModelLeases leases;
    private final OpticalTileChanges tileChanges;
    private final LongConsumer sectionChanged;
    private final Long2ObjectOpenHashMap<CommittedTile> committed = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectMap<CommittedTile> committedView = Long2ObjectMaps.unmodifiable(committed);
    private final Long2ObjectLinkedOpenHashMap<StagedTile> staged = new Long2ObjectLinkedOpenHashMap<>();
    private final Long2ObjectLinkedOpenHashMap<List<Retired>> clears = new Long2ObjectLinkedOpenHashMap<>();
    private ClientLevel level;
    private int epoch;
    private boolean resetPending;

    OpticalTerrainPublication(OpticalModelLeases leases, OpticalTileChanges tileChanges, LongConsumer sectionChanged) {
        this.leases = leases;
        this.tileChanges = tileChanges;
        this.sectionChanged = sectionChanged;
    }

    ClientLevel level() { return level; }
    int epoch() { return epoch; }
    Long2ObjectMap<CommittedTile> committed() { return committedView; }
    CommittedTile committed(long section) { return committed.get(section); }
    List<StagedTile> candidates() { return new ArrayList<>(staged.values()); }
    long[] clearSlots() { return clears.keySet().toLongArray(); }
    boolean resetPending() { return resetPending; }
    boolean safetyComplete() { return !resetPending && clears.isEmpty(); }
    boolean hasStaged() { return !staged.isEmpty(); }
    boolean hasWork() { return resetPending || !staged.isEmpty() || !clears.isEmpty(); }
    int pendingTiles() { return staged.size() + clears.size(); }

    boolean current(Geometry geometry) {
        return tileChanges.current(geometry, level, epoch);
    }

    StagedTile staged(long section, long slot) {
        var candidate = staged.get(slot);
        return candidate != null && candidate.geometry().section() == section ? candidate : null;
    }

    Tile latest(long section, long slot) {
        var candidate = staged(section, slot);
        if (candidate != null) return candidate.tile();
        var visible = committed.get(section);
        return visible == null ? null : visible.tile();
    }

    boolean settled(long section, long slot) {
        var visible = committed.get(section);
        return visible != null && current(visible.geometry()) && visible.lightRevision().equals(tileChanges.lightRevision(section))
            && staged(section, slot) == null && !clears.containsKey(slot);
    }

    void reset(ClientLevel level, int epoch) {
        clear();
        this.level = level;
        this.epoch = epoch;
        resetPending = true;
    }

    void clear() {
        staged.values().forEach(candidate -> release(candidate.tile()));
        committed.values().forEach(visible -> release(visible.tile()));
        clears.values().forEach(this::release);
        staged.clear();
        committed.clear();
        clears.clear();
        resetPending = false;
    }

    void acknowledgeReset() {
        resetPending = false;
        // The full clear also covered every slot queued before it.
        for (long slot : clearSlots()) acknowledgeClear(slot);
    }

    void stage(Geometry geometry, Tile tile) {
        long section = geometry.section();
        var replaced = staged.put(geometry.slot(), new StagedTile(geometry, tile));
        if (replaced != null && replaced.tile() != tile) release(replaced.tile());
        var visible = committed.get(section);
        if (visible != null && visible.geometry() != geometry) {
            committed.remove(section);
            retire(visible.geometry().slot(), section, visible.tile());
        }
    }

    void cancel(long slot) {
        var candidate = staged.remove(slot);
        if (candidate != null) release(candidate.tile());
    }

    void invalidate(long section, long slot) {
        if (staged(section, slot) != null) cancel(slot);
        var visible = committed.remove(section);
        if (visible != null) retire(visible.geometry().slot(), section, visible.tile());
    }

    // The cleared tile keeps its CPU geometry and leases as a staged repair candidate.
    void demoteForLightRepair(long section) {
        var visible = committed.remove(section);
        if (visible == null) return;
        long slot = visible.geometry().slot();
        if (!staged.containsKey(slot)) {
            retain(visible.tile());
            staged.put(slot, new StagedTile(visible.geometry(), visible.tile()));
        }
        retire(slot, section, visible.tile());
    }

    void acknowledgeClear(long slot) {
        var retired = clears.remove(slot);
        if (retired == null) return;
        for (var tile : retired) sectionChanged.accept(tile.section());
        release(retired);
    }

    boolean accepts(StagedTile candidate, LightRevision revision) {
        var geometry = candidate.geometry();
        return safetyComplete() && staged.get(geometry.slot()) == candidate && current(geometry)
            && revision.equals(tileChanges.lightRevision(geometry.section()));
    }

    boolean commit(StagedTile candidate, LightRevision revision) {
        if (!accepts(candidate, revision)) return false;
        var geometry = candidate.geometry();
        long section = geometry.section();
        staged.remove(geometry.slot());
        var previous = committed.put(section, new CommittedTile(geometry, candidate.tile(), revision));
        if (previous != null && previous.tile() != candidate.tile()) release(previous.tile());
        tileChanges.lightsPublished(section, revision);
        sectionChanged.accept(section);
        return true;
    }

    boolean lightPublished(long section, LightRevision revision) {
        var visible = committed.get(section);
        if (visible == null || !current(visible.geometry()) || !revision.equals(tileChanges.lightRevision(section))) return false;
        committed.put(section, new CommittedTile(visible.geometry(), visible.tile(), revision));
        tileChanges.lightsPublished(section, revision);
        return true;
    }

    // A partial transfer leaves the slot's texels uncertain, so the slot must be cleared before any readiness.
    void uploadFailed(long slot) {
        var candidate = staged.get(slot);
        if (candidate == null) return;
        long section = candidate.geometry().section();
        var visible = committed.get(section);
        if (visible != null && visible.geometry().slot() == slot) {
            committed.remove(section);
            retire(slot, section, visible.tile());
        }
        retain(candidate.tile());
        retire(slot, section, candidate.tile());
    }

    private void retire(long slot, long section, Tile tile) {
        clears.computeIfAbsent(slot, ignored -> new ArrayList<>()).add(new Retired(section, tile));
    }

    private void release(List<Retired> retired) {
        for (var tile : retired) release(tile.tile());
    }

    private void retain(Tile tile) {
        for (int model : tile.resident().models()) leases.pin(model);
    }

    private void release(Tile tile) {
        for (int model : tile.resident().models()) leases.release(model);
    }
}
