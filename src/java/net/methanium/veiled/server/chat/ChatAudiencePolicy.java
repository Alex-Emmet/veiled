package net.methanium.veiled.server.chat;

import java.util.Objects;
import java.util.UUID;

public final class ChatAudiencePolicy {
    private ChatAudiencePolicy() {}

    public enum Kind { PARTICIPANT, OBSERVER, ADMIN_OBSERVER, OTHER }

    public record Member(UUID playerId, UUID matchId, Kind kind, boolean active) {
        public Member {
            Objects.requireNonNull(playerId);
            Objects.requireNonNull(kind);
            if (active && observerKind(kind) && matchId == null)
                throw new IllegalArgumentException("Active observer requires a match");
        }
        public boolean observer() { return observerKind(kind); }
    }

    private static boolean observerKind(Kind kind) {
        return kind == Kind.OBSERVER || kind == Kind.ADMIN_OBSERVER;
    }

    public static boolean mayDeliver(Member source, Member target, boolean publicMessage, boolean localAudienceAllows) {
        Objects.requireNonNull(source);
        Objects.requireNonNull(target);
        if (publicMessage || source.playerId().equals(target.playerId())) return true;
        if (!source.active() || !target.active()) return false;
        if (source.observer()) return target.observer() && source.matchId().equals(target.matchId());
        return localAudienceAllows;
    }
}
