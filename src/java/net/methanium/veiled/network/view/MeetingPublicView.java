package net.methanium.veiled.network.view;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.meeting.MeetingState;

public record MeetingPublicView(
    MeetingState state,
    UUID currentNominee,
    List<UUID> boardOccupants,
    long meetingRemainingTicks,
    long nominationEndTick
) {}
