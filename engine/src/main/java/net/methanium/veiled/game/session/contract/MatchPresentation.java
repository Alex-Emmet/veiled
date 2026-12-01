package net.methanium.veiled.game.session.contract;

import java.util.UUID;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.history.output.FinalHistorySnapshot;
import net.methanium.veiled.game.session.ending.MatchEndPreparation;

public interface MatchPresentation {
    default void matchEndPreparationFailed(RuntimeException failure) {}
    /** Accepts a frozen history idempotently when retried with the same snapshot object. */
    void sealHistory(FinalHistorySnapshot history);
    boolean historySealed();
    default boolean finalHistoryAvailable() { return false; }
    default net.methanium.veiled.game.history.output.DetachedHistoryWork prepareFinalHistory() { return null; }
    default net.methanium.veiled.game.session.ending.MatchEndPresentation prepareMatchEnd() { return null; }
    default void startMatchEndPreparation(FinalHistorySnapshot history) {}
    default MatchEndPreparation pollMatchEndPreparation() {
        var plan = prepareMatchEnd();
        return plan == null ? null : new MatchEndPreparation.Ready(plan);
    }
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
    default void notice(UUID playerId, MatchNotice notice) {
        splash(playerId, notice.titleKey(), notice.subtitleKey(), notice.argument());
    }
    default void noticeAll(MatchNotice notice) {
        splashAll(notice.titleKey(), notice.subtitleKey(), notice.argument());
    }
}
