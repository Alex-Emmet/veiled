package net.methanium.veiled.client.presentation;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.*;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.minecraft.network.chat.Component;

public final class MatchPhaseText {
    private MatchPhaseText() {}

    public static String key(MatchPhase phase, MeetingState meeting) {
        if (phase == MatchPhase.MEETING) return switch (meeting) {
            case POSITIONING -> "meeting_positioning";
            case DISCUSSION -> "discussion";
            case NOMINATION_PENDING -> "nomination";
            case RETURNING_TO_SEATS -> "returning_to_seats";
            case VOTING -> "voting";
            case EXECUTION_POSITIONING -> "execution_positioning";
            case EXECUTING -> "execution";
            case FINISHED -> "meeting_finished";
        };
        return switch (phase) {
            case STARTING, NIGHT_SELECTION, NIGHT_RESOLUTION -> "night";
            case MORNING -> "morning";
            case FREE_DAY -> "free_day";
            case RETURN_HOME -> "return_home";
            case GAME_END -> "game_end";
            case MEETING -> throw new IllegalStateException("Meeting handled above");
        };
    }

    public static Component text(MatchPhase phase, MeetingState meeting) {
        return Component.translatable("hud.veiled.phase." + key(phase, meeting));
    }
}
