package net.methanium.veiled.client.hosting;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.HostLaunchRequest;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.hosting.protocol.admission.AdmissionPolicy;
import net.methanium.veiled.hosting.protocol.session.SharingMode;

record HostLaunchDraft(UUID profile, HostLaunchRequest.LaunchMode mode, MapRelease release, SharingMode sharing,
                       AdmissionPolicy admission, boolean allowOfflineAccounts) {
    HostLaunchDraft {
        Objects.requireNonNull(profile);
        Objects.requireNonNull(mode);
        Objects.requireNonNull(sharing);
        Objects.requireNonNull(admission);
        if (mode == HostLaunchRequest.LaunchMode.RESUME_PROFILE && release != null)
            throw new IllegalArgumentException("Resume resolves the saved release");
    }

    boolean resume() { return mode == HostLaunchRequest.LaunchMode.RESUME_PROFILE; }

    HostLaunchRequest request() {
        if (!resume() && release == null) throw new IllegalStateException("No map selected");
        return new HostLaunchRequest(profile, mode, release, HostLaunchRequest.OverridePolicy.PRESERVE, allowOfflineAccounts);
    }
}
