package net.methanium.veiled.client.atmosphere.scene;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.methanium.veiled.client.atmosphere.scene.model.OpticalModelAtlas;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainPublication.CommittedTile;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainTile.SeedChanges;
import net.methanium.veiled.client.atmosphere.temporal.ClientLightingChanges.ReactiveRegion;
import net.minecraft.util.Mth;
import org.joml.Vector3i;

// Visibility changes also change radiance; surface-colour edits change only radiance.
public final class OpticalChangePublication {
    public static final int SECTIONS = OpticalChangeFootprint.CAPACITY;

    public enum Stream {
        VISIBILITY("veiledVisibilityChange"),
        RADIANCE("veiledDirtySeed");

        private final String uniformPrefix;

        Stream(String uniformPrefix) { this.uniformPrefix = uniformPrefix; }

        public String uniformPrefix() { return uniformPrefix; }
    }

    // Each footprint covers the interval from the previous published snapshot to this one.
    record Snapshot(int visibilityRevision, OpticalChangeFootprint.Snapshot visibility,
            OpticalChangeFootprint.Snapshot radiance) {
        OpticalChangeFootprint.Snapshot changes(Stream stream) {
            return stream == Stream.VISIBILITY ? visibility : radiance;
        }
    }

    private final OpticalAnimationChanges animation = new OpticalAnimationChanges();
    private final OpticalChangeFootprint visibility = new OpticalChangeFootprint();
    private final OpticalChangeFootprint radiance = new OpticalChangeFootprint();
    private int visibilityRevision;
    private Snapshot published;

    void visibilityChanged(long section) {
        visibility.add(section);
        radiance.add(section);
    }

    void radianceChanged(long section) {
        radiance.add(section);
    }

    void lanternChanged(ReactiveRegion influence) {
        var bounds = new SeedChanges(Mth.floor(influence.minX()), Mth.floor(influence.minY()), Mth.floor(influence.minZ()),
            Mth.ceil(influence.maxX()), Mth.ceil(influence.maxY()), Mth.ceil(influence.maxZ()));
        visibility.addBounds(bounds);
        radiance.addBounds(bounds);
    }

    void invalidate() {
        visibility.invalidate();
        radiance.invalidate();
    }

    void updateResidents(Long2ObjectMap<CommittedTile> tiles, OpticalModelAtlas atlas) {
        animation.updateResidents(tiles, atlas);
    }

    boolean publishAnimation() {
        return animation.publish(this);
    }

    // Call only after the uploads these changes describe have committed.
    void publish() {
        var visible = visibility.publish();
        if (visible.size() != 0) visibilityRevision++;
        published = new Snapshot(visibilityRevision, visible, radiance.publish());
    }

    void withdraw() {
        published = null;
    }

    Snapshot published() {
        return published;
    }

    void clearResidents() {
        animation.clear();
    }

    public static int visibilityRevision() {
        var snapshot = IrisOpticalScene.publishedChanges();
        return snapshot == null ? 0 : snapshot.visibilityRevision();
    }

    public static Vector3i minimum(Stream stream) {
        var changes = changes(stream);
        var bounds = changes == null ? null : changes.bounds();
        return bounds == null ? new Vector3i(1) : new Vector3i(bounds.minX(), bounds.minY(), bounds.minZ());
    }

    public static Vector3i maximum(Stream stream) {
        var changes = changes(stream);
        var bounds = changes == null ? null : changes.bounds();
        return bounds == null ? new Vector3i() : new Vector3i(bounds.maxX(), bounds.maxY(), bounds.maxZ());
    }

    public static int sectionCount(Stream stream) {
        var changes = changes(stream);
        return changes == null ? -1 : changes.size();
    }

    public static Vector3i section(Stream stream, int index) {
        var changes = changes(stream);
        return changes == null ? new Vector3i() : changes.section(index);
    }

    private static OpticalChangeFootprint.Snapshot changes(Stream stream) {
        var snapshot = IrisOpticalScene.publishedChanges();
        return snapshot == null ? null : snapshot.changes(stream);
    }
}
