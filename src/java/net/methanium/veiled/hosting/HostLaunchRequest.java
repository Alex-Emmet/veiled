package net.methanium.veiled.hosting;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

public record HostLaunchRequest(UUID profileId, LaunchMode mode, MapRelease selectedRelease, OverridePolicy overrides,
        boolean allowOfflineAccounts) {
    public enum LaunchMode { HOST_SELECTED, RESUME_PROFILE }
    public enum OverridePolicy { PRESERVE, CLEAR }
    public HostLaunchRequest(UUID profileId, LaunchMode mode, MapRelease selectedRelease, OverridePolicy overrides) {
        this(profileId, mode, selectedRelease, overrides, false);
    }
    public HostLaunchRequest {
        Objects.requireNonNull(profileId);
        Objects.requireNonNull(mode);
        Objects.requireNonNull(overrides);
        if ((mode == LaunchMode.HOST_SELECTED) != (selectedRelease != null))
            throw new IllegalArgumentException("Launch selection disagrees with mode");
    }
}
