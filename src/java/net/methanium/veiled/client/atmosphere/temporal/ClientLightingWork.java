package net.methanium.veiled.client.atmosphere.temporal;

import net.methanium.veiled.client.atmosphere.temporal.ClientLightingChanges.ReactiveRegion;

public interface ClientLightingWork {
    record Snapshot(boolean unscoped, ReactiveRegion region) {
        public static final Snapshot EMPTY = new Snapshot(false, null);
    }

    boolean veiled$enqueueScopedLight(Runnable update, ReactiveRegion region);

    Snapshot veiled$snapshotLightWork();
}
