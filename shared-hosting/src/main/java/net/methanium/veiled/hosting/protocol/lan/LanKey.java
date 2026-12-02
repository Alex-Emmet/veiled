package net.methanium.veiled.hosting.protocol.lan;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.protocol.session.SessionKey;

public sealed interface LanKey {
    record Managed(SessionKey session) implements LanKey { public Managed { Objects.requireNonNull(session); } }
    record Dedicated(UUID serverEpoch) implements LanKey { public Dedicated { Objects.requireNonNull(serverEpoch); } }
}
