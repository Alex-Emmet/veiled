package net.methanium.veiled.game;

import java.util.UUID;
import net.methanium.veiled.game.meeting.VoteIntent;
import net.methanium.veiled.network.notice.UiNoticePriority;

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
    default void playVoteSound(UUID playerId, VoteIntent intent) {}
    void splash(UUID playerId, String title, String subtitle);
    default void splash(UUID playerId, String title, String subtitle, String argument) {
        splash(playerId, title, subtitle);
    }
    void splashAll(String title, String subtitle);
    void splashAll(String title, String subtitle, String argument);
    default void splash(UUID playerId, String title, String subtitle, String argument, UiNoticePriority priority, String group) {
        splash(playerId, title, subtitle, argument);
    }
    default void splashAll(String title, String subtitle, String argument, UiNoticePriority priority, String group) {
        splashAll(title, subtitle, argument);
    }
}
