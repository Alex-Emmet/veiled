package net.methanium.veiled.client.navigation;

import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyCursor;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyCursor.Pose;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyCursor.State;
import net.methanium.veiled.infrastructure.navigation.path.GuidedRouteWindow;
import net.minecraft.world.phys.Vec3;

final class ClientGuidedProgress {
    private static final int QUEUE_LIMIT = 256;
    private static final int TRACE_ALLOWANCE = 512;

    private long itineraryRevision, nextItineraryRevision;
    private GuidedRouteWindow offered;
    private AuthoredJourneyCursor cursor;
    private long epoch, sequence;
    private Pose observed;

    long reserveItinerary() {
        if (itineraryRevision == 0) itineraryRevision = ++nextItineraryRevision;
        return itineraryRevision;
    }

    void releaseItinerary() { itineraryRevision = 0; }
    void offer(GuidedRouteWindow next) { offered = next; }
    boolean active() { return cursor != null; }
    Vec3 tracedFeet() { return cursor.tracedFeet(); }

    boolean start(GuidedRouteWindow first, Pose pose, long motionEpoch) {
        if (first.itineraryRevision() != itineraryRevision) return false;
        clear();
        try {
            cursor = new AuthoredJourneyCursor(first, motionEpoch, 0, pose, QUEUE_LIMIT);
            observed = pose;
        } catch (IllegalArgumentException rejected) {
            clear();
            return false;
        }
        epoch = motionEpoch;
        sequence = 0;
        return true;
    }

    State follow(ClientRoutePlayback playback, Vec3 feet, boolean grounded, AuthoredJourneyCursor.Movement movement) {
        if (offered != null && offered.geometry().startSegment() <= cursor.sourceSegment()) {
            if (!cursor.install(offered)) return State.REATTACH;
            offered = null;
        }
        Pose pose;
        try {
            pose = new Pose(feet, grounded);
        } catch (IllegalArgumentException invalid) {
            return State.REATTACH;
        }
        if (!pose.equals(observed)) {
            cursor.observe(epoch, ++sequence, pose);
            observed = pose;
        }
        var state = cursor.advance(TRACE_ALLOWANCE, movement);
        if (state != State.REATTACH) project(playback);
        return state;
    }

    void render(ClientRoutePlayback playback, long generation) {
        project(playback);
        NavigationPathRenderer.authoredProgress(generation, playback.progress.segmentIndex(), playback.progress.fraction());
    }

    private void project(ClientRoutePlayback playback) {
        var window = playback.current;
        int segments = window.route().segments().size();
        long local = cursor.sourceSegment() - window.startSegment();
        if (segments == 0 || local < 0) return;
        if (local >= segments) playback.progress.moveTo(segments - 1, 1);
        else playback.progress.moveTo(Math.toIntExact(local), cursor.fraction());
    }

    void clear() {
        cursor = null;
        offered = null;
        observed = null;
    }
}
