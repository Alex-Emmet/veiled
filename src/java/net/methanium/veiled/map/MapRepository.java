package net.methanium.veiled.map;

import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class MapRepository {
    private final MapStore store = new MapStore();
    private final Map<String, MapDefinition> maps = new LinkedHashMap<>();
    private final MapEditorService editor = new MapEditorService(this);

    public MapRepository() { reload(); }

    public MapDefinition get(String id) { return maps.get(id); }

    public MapDefinition require(String id) {
        MapDefinition map = maps.get(id);
        if (map == null) throw new IllegalArgumentException("Unknown map: " + id);
        return map;
    }

    public Collection<MapDefinition> all() { return List.copyOf(maps.values()); }

    public void reload() {
        maps.clear();
        try {
            for (MapDefinition map : store.loadAll()) maps.put(map.id(), map);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to load Veiled maps", exception);
        }
    }

    public void save(MapDefinition map) {
        try {
            store.save(map);
            maps.put(map.id(), map);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to save map " + map.id(), exception);
        }
    }

    MapEditorService editorInternal() { return editor; }
}
