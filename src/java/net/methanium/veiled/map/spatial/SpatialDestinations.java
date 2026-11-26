package net.methanium.veiled.map.spatial;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathDestinationBinding;
import net.methanium.veiled.map.persistence.PathSourceRepository.Destination;

public final class SpatialDestinations {
    private SpatialDestinations() {}

    public static List<PositionRegion> required(MapDefinition map) {
        var targets = new ArrayList<PositionRegion>();
        if (map.daySpawn() != null) targets.add(map.daySpawn());
        for (var location : map.spatial().locations()) targets.add(location.target());
        if (map.kind() == MapKind.MATCH) {
            if (map.meetingArea() != null) targets.add(map.meetingArea());
            for (var slot : map.playerSlots()) {
                if (slot.house() != null) targets.add(slot.house());
            }
            targets.addAll(map.executionPositions());
        }
        return List.copyOf(targets);
    }

    public static Destination resolve(PathDestinationBinding binding, MapDefinition map, List<Destination> destinations) {
        if (binding.objectId() == null && map.kind() == MapKind.MATCH && map.playerSlots().stream()
                .map(slot -> slot.meetingSeat()).anyMatch(seat -> seat != null && binding.destination().equals(DestinationKey.of(seat)))) {
            return null;
        }
        return resolve(binding, destinations);
    }

    public static Destination resolve(PathDestinationBinding binding, List<Destination> destinations) {
        Destination found = null;
        for (var object : destinations) {
            boolean matches = binding.objectId() != null ? binding.objectId().equals(object.id())
                : binding.destination().equals(DestinationKey.of(object.target()));
            if (!matches) continue;
            if (found != null) return null;
            found = object;
        }
        return found;
    }
}
