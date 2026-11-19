package net.methanium.veiled.client.screen.recap;

import java.util.*;
import java.util.stream.Collectors;
import net.methanium.veiled.presentation.recap.model.*;

/** References are resolved exclusively against this immutable completed document. */
public final class RecapReferenceContext {
    private final Map<String, RecapRole> roles;
    private final Map<UUID, String> names;
    private final Map<String, String> settings;
    public RecapReferenceContext(MatchRecap recap) {
        roles = recap.roles().stream().collect(Collectors.toUnmodifiableMap(RecapRole::id, role -> role));
        names = recap.players().stream().collect(Collectors.toUnmodifiableMap(RecapPlayer::id, RecapPlayer::name));
        settings = recap.settings();
    }
    public Optional<RecapRole> role(String id) { return Optional.ofNullable(roles.get(id)); }
    public String playerName(UUID id) { return names.getOrDefault(id, "?"); }
    public Map<String, String> capturedSettings() { return settings; }
    public boolean permits(RecapLink link) {
        if (link instanceof RecapLink.Role role) return roles.containsKey(role.roleId());
        try { RecapTextRenderer.term(link); return true; } catch (IllegalArgumentException invalid) { return false; }
    }
}
