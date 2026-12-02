package net.methanium.veiled.server.presentation;

import net.methanium.veiled.server.*;

import java.util.UUID;
import net.methanium.veiled.server.audience.MatchAudienceService;

public final class PlayerVisibilityService {
    private final MatchAudienceService audience;
    private final java.util.Set<UUID> preparing = new java.util.HashSet<>();

    public PlayerVisibilityService(MatchAudienceService audience) { this.audience = audience; }

    public boolean mayTrack(UUID subject, UUID viewer) {
        if (preparing.contains(subject)) return false;
        var entry = audience.find(subject).orElse(null);
        if (entry == null || entry.administrative()) return true;
        return audience.find(viewer).map(other -> other.matchId().equals(entry.matchId())).orElse(false);
    }

    public void prepare(UUID subject) { preparing.add(subject); }
    public void prepared(UUID subject) { preparing.remove(subject); }
}
