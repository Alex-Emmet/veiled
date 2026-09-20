package net.methanium.veiled.map;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class MapManager {
    private final MapStore store = new MapStore();
    private final MapEditorService editor = new MapEditorService(this);
    private final Map<String, MapDefinition> maps = new LinkedHashMap<>();
    private String selectedId;

    public MapManager() {
        reload();
        if (maps.isEmpty()) {
            MapDefinition development = developmentMap();
            maps.put(development.id(), development);
        }
    }

    public void reload() {
        String previousSelection = selectedId;
        maps.clear();
        try {
            for (MapDefinition map : store.loadAll()) {
                maps.put(map.id(), map);
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to load Veiled maps", exception);
        }
        selectedId = previousSelection != null && maps.containsKey(previousSelection)
            ? previousSelection : null;
    }

    public MapDefinition get(String id) {
        return maps.get(id);
    }

    public void select(String id) {
        if (!maps.containsKey(id)) {
            throw new IllegalArgumentException("Unknown map: " + id);
        }
        selectedId = id;
    }

    public MapDefinition selected() {
        return selectedId == null ? null : maps.get(selectedId);
    }

    public void save(MapDefinition map) {
        try {
            store.save(map);
            maps.put(map.id(), map);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to save map " + map.id(), exception);
        }
    }

    public Map<String, MapDefinition> all() {
        return Map.copyOf(maps);
    }

    public MapEditorService editor() {
        return editor;
    }

    private static MapDefinition developmentMap() {
        List<PositionRegion> houses = new ArrayList<>();
        List<PositionRegion> seats = new ArrayList<>();
        for (int index = 0; index < 8; index++) {
            double angle = index * Math.PI / 4;
            houses.add(region(12 * Math.cos(angle), 64, 12 * Math.sin(angle), 2));
            seats.add(region(6 * Math.cos(angle), 64, 6 * Math.sin(angle), 2));
        }

        return new MapDefinition(
            "development",
            "Development",
            "minecraft:overworld",
            region(0, 64, 0, 3),
            region(0, 64, 0, 3),
            region(0, 64, 0, 2),
            houses,
            seats,
            List.of(region(0, 64, 0, 2)),
            32
        );
    }

    private static PositionRegion region(double x, double y, double z, double radius) {
        return new PositionRegion("minecraft:overworld", x, y, z, 0, 0, radius);
    }
}
