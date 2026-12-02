package net.methanium.veiled.game.mechanics.action.resolution;

import net.methanium.veiled.game.mechanics.meeting.board.BoardPlacementEffect;

public record NominationPlacementEffect(long nominationId, BoardPlacementEffect effect) {}
