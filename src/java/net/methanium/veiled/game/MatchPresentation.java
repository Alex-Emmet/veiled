package net.methanium.veiled.game;

import java.util.UUID;

public interface MatchPresentation {
    void beginMatch();
    void restoreParticipant(UUID playerId);
    void revealLifeState(UUID playerId);
    void revealAllLifeStates();
    boolean publiclyAlive(UUID playerId);
    void endMatch();
    void setNomineeGlow(UUID playerId, boolean glowing);
    void setDefendingSpeaker(UUID playerId, double gain);
    void clearDefendingSpeaker();
    void splash(UUID playerId, String title, String subtitle);
    default void splash(UUID playerId, String title, String subtitle, String argument) {
        splash(playerId, title, subtitle);
    }
    void splashAll(String title, String subtitle);
    void splashAll(String title, String subtitle, String argument);
}
