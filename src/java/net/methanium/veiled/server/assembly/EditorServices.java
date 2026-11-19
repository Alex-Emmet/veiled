package net.methanium.veiled.server.assembly;

import net.methanium.veiled.map.authoring.MapEditorService;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.network.receiver.mapeditor.MapEditorViewPublisher;
import net.minecraft.server.MinecraftServer;

/** The shared editor document and runtime registry. */
public record EditorServices(EditorRuntimeRegistry runtimes, MapEditorService editor) {
    static EditorServices create(MinecraftServer server, MapRepository maps) {
        var runtimes = new EditorRuntimeRegistry();
        var publisher = new MapEditorViewPublisher(server, runtimes);
        return new EditorServices(runtimes, new MapEditorService(maps, runtimes, publisher));
    }
}
