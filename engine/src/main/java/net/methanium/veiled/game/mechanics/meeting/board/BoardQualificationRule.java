package net.methanium.veiled.game.mechanics.meeting.board;

import java.util.Optional;

@FunctionalInterface
public interface BoardQualificationRule {
    Optional<BoardQualificationBlock> block(BoardQualificationContext context);
}
