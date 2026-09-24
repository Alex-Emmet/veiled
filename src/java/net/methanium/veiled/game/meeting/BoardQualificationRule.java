package net.methanium.veiled.game.meeting;

import java.util.Optional;

@FunctionalInterface
public interface BoardQualificationRule {
    Optional<BoardQualificationBlock> block(BoardQualificationContext context);
}
