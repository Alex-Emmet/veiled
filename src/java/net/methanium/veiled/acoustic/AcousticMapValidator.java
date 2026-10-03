package net.methanium.veiled.acoustic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.validation.ValidationReport;
import net.minecraft.core.BlockPos;

public final class AcousticMapValidator {
    public ValidationReport validate(MapDefinition map, AcousticTopology topology) {
        var issues = new ArrayList<ValidationIssue>();
        Map<AcousticRoomId, Integer> houses = new HashMap<>();
        for (var pos : topology.outsideBorders()) issues.add(error("Room border outside the play area at " + pos));
        for (int i = 0; i < map.playerSlots().size(); i++) {
            var house = map.playerSlots().get(i).house();
            if (house == null) {
                issues.add(error("Player slot " + i + " has no house anchor."));
                continue;
            }
            var pos = BlockPos.containing(house.x(), house.y(), house.z());
            var room = topology.locateRoom(house);
            if (topology.typeAt(pos) != AcousticCellType.AIR || room == null) {
                issues.add(error("Player slot " + i + " house does not resolve to an AIR night room."));
                continue;
            }
            Integer previous = houses.putIfAbsent(room, i);
            if (previous != null) issues.add(error("Player slots " + previous + " and " + i
                + " share the same night room. Check room borders around their houses."));
        }
        for (var pos : topology.roomBorderPositions()) {
            if (!map.playArea().contains(pos.getX(), pos.getZ())) issues.add(error("Room border outside the play area at " + pos));
        }
        for (var portal : topology.portals()) {
            if (portal.kind() == null || topology.typeAt(portal.position()) != AcousticCellType.PORTAL)
                issues.add(error("Invalid portal at " + portal.position()));
        }
        return new ValidationReport(issues);
    }

    private static ValidationIssue error(String message) {
        return new ValidationIssue(IssueSeverity.ERROR, "map.acoustic.invalid", "acoustics", java.util.List.of(message));
    }
}
