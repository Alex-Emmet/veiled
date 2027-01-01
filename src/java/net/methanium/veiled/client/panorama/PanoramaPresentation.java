package net.methanium.veiled.client.panorama;

import java.util.Objects;
import net.methanium.veiled.client.panorama.minecraft.PanoramaTextures;
import net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef;

/** A displayed owner retains its image independently of the cache and queued GUI frames. */
public final class PanoramaPresentation implements AutoCloseable {
    // Matches the former .1 degrees per realtime tick. Recovery is capped at 100 ms.
    private final PanoramaMotion motion = new PanoramaMotion(2, 100_000_000L);
    private MapPanoramaRef displayed;
    private PanoramaTextures textures;
    private long lastNanos;
    private int veil;
    private boolean revealing;
    private boolean preserveHeading;
    public record Snapshot(MapPanoramaRef reference, PanoramaTextures textures, float yaw, float pitch, int veilAlpha) {}

    public void advance(PanoramaFrameClock.Stamp frame, MapPanoramaRef requested, double speed, boolean visible) {
        long elapsed = lastNanos == 0 ? 0 : Math.clamp(frame.nanos() - lastNanos, 0, 100_000_000L);
        lastNanos = frame.nanos();
        motion.advance(frame, speed, visible);
        if(textures!=null && !textures.usable()){textures.release();textures=null;}
        if (!visible) return;
        var ready = requested == null ? null : ClientPanoramas.texture(requested.contentDigest());
        if (!Objects.equals(displayed, requested) || textures == null && ready != null) {
            if (requested != null && ready == null) {
                veil=Math.max(0,veil-(int)(elapsed*255/150_000_000L));
                return;
            }
            if (textures == null || speed == 0) swap(requested, ready);
            else {
                revealing = false;
                veil = Math.min(255, veil + (int)(elapsed * 255 / 150_000_000L));
                if (veil == 255) swap(requested, ready);
            }
        } else if (revealing) {
            veil = Math.max(0, veil - (int)(elapsed * 255 / 150_000_000L));
            if (veil == 0) revealing = false;
        }
    }

    private void swap(MapPanoramaRef reference, PanoramaTextures ready) {
        var previous = textures;
        boolean retainHeading=preserveHeading && Objects.equals(displayed,reference);
        textures = ready == null ? null : ready.retain();
        displayed = reference;
        if (!retainHeading) motion.reset(reference == null ? 0 : reference.initialYaw());
        preserveHeading = false;
        revealing = true;
        if (previous != null) previous.release();
    }
    public Snapshot snapshot(float yawOffset, float pitch) {
        return new Snapshot(displayed, textures, motion.yaw() + yawOffset, pitch, veil);
    }
    public boolean displays(MapPanoramaRef reference) { return textures != null && Objects.equals(displayed, reference); }
    public void reload() {
        if (textures != null) textures.release();
        textures = null;
        preserveHeading = true;
        // Without a panorama nothing would load and lift the veil again.
        veil = displayed == null ? 0 : 255;
        lastNanos = 0;
    }
    @Override public void close() {
        if (textures != null) textures.release();
        textures = null;
        displayed = null;
        motion.reset(0);
        veil = 0;
        lastNanos = 0;
        preserveHeading=false;revealing=false;
    }
}
