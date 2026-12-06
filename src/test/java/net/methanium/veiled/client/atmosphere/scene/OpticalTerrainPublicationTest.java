package net.methanium.veiled.client.atmosphere.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainPublication.StagedTile;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainTile.ResidentTile;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainTile.Tile;
import net.methanium.veiled.client.atmosphere.scene.OpticalTileChanges.Geometry;
import net.methanium.veiled.client.atmosphere.scene.model.OpticalModelLeases;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import org.junit.jupiter.api.Test;

final class OpticalTerrainPublicationTest {
    private static final long A = SectionPos.asLong(0, 0, 0), B = SectionPos.asLong(1, 0, 0), C = SectionPos.asLong(-5, 0, 0);
    private static final long SLOT_A = 10, SLOT_B = 11;

    private static final class CountingLeases implements OpticalModelLeases {
        final Int2IntOpenHashMap leases = new Int2IntOpenHashMap();

        @Override public void pin(int model) { leases.addTo(model, 1); }
        @Override public void release(int model) {
            if (leases.addTo(model, -1) <= 0) throw new AssertionError("Released model " + model + " without a lease");
        }
        @Override public boolean rowAvailable() { return true; }
        int count(int model) { return leases.get(model); }
    }

    private final CountingLeases leases = new CountingLeases();
    private final OpticalTileChanges changes = new OpticalTileChanges();
    private final OpticalChangeFootprint footprint = new OpticalChangeFootprint();
    private final OpticalTerrainPublication publication = new OpticalTerrainPublication(leases, changes, footprint::add);

    OpticalTerrainPublicationTest() {
        publication.reset(null, 1);
        publication.acknowledgeReset();
        footprint.publish();
    }

    // Mirrors a capture: the candidate holds the leases it pinned.
    private Tile capture(int... models) {
        for (int model : models) leases.pin(model);
        return new Tile(new ResidentTile(null, null, null, models, false, 0, false, true, 0, 0, 0), new int[0], new int[0]);
    }

    private StagedTile stage(long section, long slot, int... models) {
        var geometry = changes.geometry(section, slot);
        if (geometry == null) geometry = changes.claim(null, publication.epoch(), section, slot);
        publication.stage(geometry, capture(models));
        return publication.staged(section, slot);
    }

    // Fake acknowledgement: the GL commands for this candidate succeeded.
    private boolean upload(StagedTile candidate) {
        var revision = changes.lightRevision(candidate.geometry().section());
        return publication.accepts(candidate, revision) && publication.commit(candidate, revision);
    }

    private void acknowledgeClears() {
        for (long slot : publication.clearSlots()) publication.acknowledgeClear(slot);
    }

    @Test
    void unchangedTileStaysSampleableWhileAnotherCandidateIsDeferred() {
        assertTrue(upload(stage(A, SLOT_A, 1)));
        var deferred = stage(B, SLOT_B, 2);

        assertTrue(publication.safetyComplete());
        assertTrue(publication.settled(A, SLOT_A));
        assertFalse(publication.settled(B, SLOT_B));
        assertSame(deferred, publication.staged(B, SLOT_B));
        assertEquals(1, leases.count(1));
        assertEquals(1, leases.count(2));
    }

    @Test
    void changedTileBecomesUnknownBeforeItsRowsAreReleased() {
        assertTrue(upload(stage(A, SLOT_A, 1)));
        assertTrue(upload(stage(B, SLOT_B, 2)));

        publication.invalidate(A, SLOT_A);
        changes.forget(A, SLOT_A);
        assertNull(publication.committed(A));
        assertEquals(1, leases.count(1));
        assertFalse(publication.safetyComplete());

        publication.acknowledgeClear(SLOT_A);
        assertEquals(0, leases.count(1));
        assertTrue(publication.settled(B, SLOT_B));
        assertEquals(1, leases.count(2));
    }

    @Test
    void safetyBacklogBlocksReadinessButPositiveBacklogDoesNot() {
        assertTrue(upload(stage(A, SLOT_A, 1)));
        assertTrue(upload(stage(B, SLOT_B, 2)));
        publication.invalidate(B, SLOT_B);
        changes.forget(B, SLOT_B);
        var waiting = stage(C, SLOT_B, 3);

        assertFalse(publication.safetyComplete());
        assertFalse(upload(waiting));

        acknowledgeClears();
        assertTrue(publication.safetyComplete());
        assertTrue(publication.hasStaged());
        assertTrue(publication.settled(A, SLOT_A));
    }

    @Test
    void slotReuseRejectsTheOldStampAndAcceptsTheNewSectionOnlyAfterCommit() {
        var old = stage(A, SLOT_A, 1);
        assertTrue(upload(old));
        publication.invalidate(A, SLOT_A);
        changes.forget(A, SLOT_A);
        var reused = stage(C, SLOT_A, 2);

        assertFalse(publication.current(old.geometry()));
        assertFalse(publication.settled(C, SLOT_A));
        assertFalse(upload(reused));
        acknowledgeClears();
        assertEquals(0, leases.count(1));
        assertFalse(publication.settled(C, SLOT_A));

        assertTrue(upload(reused));
        assertTrue(publication.settled(C, SLOT_A));
        assertFalse(publication.settled(A, SLOT_A));
    }

    @Test
    void staleLightProductCannotCommitOrClearTheNewerRevision() {
        var candidate = stage(A, SLOT_A, 1);
        var captured = changes.lightRevision(A);
        changes.lightChanged(A, LightLayer.BLOCK);

        assertFalse(publication.accepts(candidate, captured));
        assertFalse(publication.commit(candidate, captured));
        assertTrue(changes.hasLightUpdates());

        assertTrue(upload(candidate));
        var refreshed = changes.lightRevision(A);
        changes.lightChanged(A, LightLayer.SKY);
        assertFalse(publication.lightPublished(A, refreshed));
        assertEquals(A, changes.nextLightUpdate());
    }

    @Test
    void lightRepairClearsTheSlotAndKeepsTheGeometryLeases() {
        assertTrue(upload(stage(A, SLOT_A, 1)));
        changes.lightChanged(A, LightLayer.SKY);
        publication.demoteForLightRepair(A);

        assertNull(publication.committed(A));
        assertNotNull(publication.staged(A, SLOT_A));
        acknowledgeClears();
        assertEquals(1, leases.count(1));
        assertTrue(upload(publication.staged(A, SLOT_A)));
        assertFalse(changes.hasLightUpdates());
        assertEquals(1, leases.count(1));
    }

    @Test
    void cancellingLightRepairKeepsTheVisibleLeaseUntilTheClear() {
        assertTrue(upload(stage(A, SLOT_A, 1)));
        changes.lightChanged(A, LightLayer.BLOCK);
        publication.demoteForLightRepair(A);
        publication.cancel(SLOT_A);

        assertEquals(1, leases.count(1));
        assertFalse(publication.safetyComplete());
        acknowledgeClears();
        assertEquals(0, leases.count(1));
    }

    @Test
    void replacingAStagedCandidateReleasesOnlyItsOwnLeases() {
        assertTrue(upload(stage(A, SLOT_A, 1, 2)));
        stage(A, SLOT_A, 2, 3);
        assertFalse(publication.settled(A, SLOT_A));
        assertEquals(2, leases.count(2));

        var latest = stage(A, SLOT_A, 3);
        assertEquals(1, leases.count(2));
        assertEquals(1, leases.count(3));
        assertNotNull(publication.committed(A));

        assertTrue(upload(latest));
        assertEquals(0, leases.count(1));
        assertEquals(0, leases.count(2));
        assertEquals(1, leases.count(3));
    }

    @Test
    void retainedCacheLeasesSurviveRetirementAndTransferOnTake() {
        var retained = new RetainedOpticalTerrain(leases, 4);
        assertTrue(upload(stage(A, SLOT_A, 1)));
        retained.retain(A, publication.committed(A).tile());
        publication.invalidate(A, SLOT_A);
        changes.forget(A, SLOT_A);
        acknowledgeClears();
        assertEquals(1, leases.count(1));

        var restored = retained.take(A, resident -> true);
        assertNotNull(restored);
        publication.stage(changes.claim(null, publication.epoch(), A, SLOT_A), restored);
        retained.clear();
        assertEquals(1, leases.count(1));
        publication.cancel(SLOT_A);
        assertEquals(0, leases.count(1));
    }

    @Test
    void epochResetDropsStagedJobsAndRejectsStaleCompletions() {
        var stale = stage(A, SLOT_A, 1);
        changes.clear();
        publication.reset(null, 2);

        assertEquals(0, leases.count(1));
        assertFalse(publication.safetyComplete());
        publication.stage(stale.geometry(), capture(4));
        publication.acknowledgeReset();
        assertFalse(publication.current(stale.geometry()));
        assertFalse(upload(publication.staged(A, SLOT_A)));
        assertNull(publication.committed(A));
    }

    @Test
    void completedChangesBeforeADeferralAreInTheFootprint() {
        assertTrue(upload(stage(A, SLOT_A, 1)));
        stage(B, SLOT_B, 2);

        var published = footprint.publish();
        assertEquals(1, published.size());
        assertEquals(0, published.section(0).x);
    }

    @Test
    void changesAcrossUnavailableFramesAccumulateUntilPublished() {
        assertTrue(upload(stage(A, SLOT_A, 1)));
        assertTrue(upload(stage(B, SLOT_B, 2)));
        footprint.publish();
        publication.invalidate(A, SLOT_A);
        changes.forget(A, SLOT_A);
        publication.invalidate(B, SLOT_B);
        changes.forget(B, SLOT_B);

        publication.acknowledgeClear(SLOT_A);
        assertFalse(publication.safetyComplete());
        publication.acknowledgeClear(SLOT_B);
        assertTrue(publication.safetyComplete());

        var published = footprint.publish();
        assertEquals(2, published.size());
        assertEquals(0, published.bounds().minX());
        assertEquals(31, published.bounds().maxX());
    }

    @Test
    void failedUploadLeavesTheCandidateUncommittedAndForcesAClear() {
        assertTrue(upload(stage(A, SLOT_A, 1)));
        var replacement = stage(A, SLOT_A, 2);

        publication.uploadFailed(SLOT_A);
        assertNull(publication.committed(A));
        assertSame(replacement, publication.staged(A, SLOT_A));
        assertFalse(publication.safetyComplete());
        assertEquals(1, leases.count(1));

        acknowledgeClears();
        assertEquals(0, leases.count(1));
        assertTrue(upload(replacement));
    }
}
