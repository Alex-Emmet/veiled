package net.methanium.veiled.game.meeting;

import java.util.UUID;

public record BoardEntry(
    UUID nominee,
    int yesVotes,
    long nominationSequence
) {}