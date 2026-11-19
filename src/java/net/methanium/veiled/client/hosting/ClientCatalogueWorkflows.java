package net.methanium.veiled.client.hosting;

import java.util.LinkedHashSet;
import java.util.Set;

public final class ClientCatalogueWorkflows {
    private static final Set<MapCatalogueFetchController> active = new LinkedHashSet<>();
    private static MapCatalogueFetchController room;
    private ClientCatalogueWorkflows() {}
    static MapCatalogueFetchController acquireRoom() {
        var view = net.methanium.veiled.client.setup.ClientRoomState.view();
        var token = net.methanium.veiled.client.session.ClientRoomSession.token();
        if (room != null && !room.owns(token, view == null ? null : view.roomEpoch())) room.close();
        if (room == null) room = new MapCatalogueFetchController();
        return room;
    }
    static void add(MapCatalogueFetchController screen) { active.add(screen); }
    static void remove(MapCatalogueFetchController screen) { active.remove(screen); if (room == screen) room = null; }
    public static void tick() { for (var screen : java.util.List.copyOf(active)) screen.tick(); }
    public static void clearRooms() {
        for (var screen : java.util.List.copyOf(active)) if (screen.roomSelection()) screen.close();
    }
}
