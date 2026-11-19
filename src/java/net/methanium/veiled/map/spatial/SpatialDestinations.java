package net.methanium.veiled.map.spatial;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.position.PositionRegion;

public final class SpatialDestinations {
    private SpatialDestinations() {}

    public static List<PositionRegion> required(MapDefinition map) {
        var targets = new ArrayList<PositionRegion>();
        if (map.daySpawn() != null) targets.add(map.daySpawn());
        for (var location : map.spatial().locations()) targets.add(location.target());
        if (map.kind() == MapKind.MATCH) {
            for (var slot : map.playerSlots()) {
                if (slot.house() != null) targets.add(slot.house());
                if (slot.meetingSeat() != null) targets.add(slot.meetingSeat());
            }
            targets.addAll(map.executionPositions());
        }
        return List.copyOf(targets);
    }
}
