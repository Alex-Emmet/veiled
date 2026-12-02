package net.methanium.veiled.game.session.contract;

import java.util.List;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;

public record MatchMap(PlayArea playArea, PositionRegion daySpawn, List<PlayerSlot> playerSlots,
        List<PositionRegion> executionPositions, PositionRegion meetingArea) {
    public MatchMap {
        playerSlots = List.copyOf(playerSlots);
        executionPositions = List.copyOf(executionPositions);
    }
}
