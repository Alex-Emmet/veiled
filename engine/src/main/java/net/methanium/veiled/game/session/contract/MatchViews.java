package net.methanium.veiled.game.session.contract;

import java.util.UUID;

public interface MatchViews {
    void publish(UUID playerId);
    void publishAll();
    default void publishAffected(java.util.Set<UUID> recipients) { recipients.forEach(this::publish); }
    void sessionEnded(UUID playerId);
    default void resynchronize(UUID playerId) { publish(playerId); }
    default String diagnostics() { return "unavailable"; }
    default void mutate(Runnable mutation) { mutation.run(); }
    default void refreshActionBindings(java.util.Set<UUID> players) {}
    default void retryPendingPublications() {}
}
