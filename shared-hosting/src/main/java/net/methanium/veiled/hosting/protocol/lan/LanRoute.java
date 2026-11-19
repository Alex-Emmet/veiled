package net.methanium.veiled.hosting.protocol.lan;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.protocol.session.SessionKey;

public sealed interface LanRoute {
    LanKey key();
    record Managed(SessionKey session, String archiveSha256) implements LanRoute {
        public Managed { Objects.requireNonNull(session); PackagePaths.requireHash(archiveSha256); }
        @Override public LanKey key() { return new LanKey.Managed(session); }
    }
    record Dedicated(UUID serverEpoch) implements LanRoute {
        public Dedicated { Objects.requireNonNull(serverEpoch); }
        @Override public LanKey key() { return new LanKey.Dedicated(serverEpoch); }
    }
}
