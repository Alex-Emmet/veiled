package net.methanium.veiled.network.view;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.meeting.MeetingState;

public record MeetingPublicView(
    MeetingState state,
    UUID currentNominee,
    UUID currentVoter,
    List<UUID> boardOccupants,
    long meetingRemainingTicks,
    long currentTurnEndTick,
    long nominationEndTick
) {}
