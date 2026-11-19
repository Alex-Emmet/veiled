package net.methanium.veiled.game.mechanics.meeting.board;

import java.util.UUID;

public record BoardEntry(
    UUID nominee,
    int placementScore,
    long nominationId
) {}
