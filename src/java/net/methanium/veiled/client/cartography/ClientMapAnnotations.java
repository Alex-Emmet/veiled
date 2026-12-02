package net.methanium.veiled.client.cartography;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.*;

import java.util.*;
import net.methanium.veiled.map.cartography.model.MapPoint;

/** Private client-only notes. No annotation is sent to the server or another player. */
public final class ClientMapAnnotations {
    public record Note(UUID id, String pageId, MapPoint point, String text) {}
    private static String identity = "";
    private static final Map<UUID, Note> notes = new LinkedHashMap<>();
    private ClientMapAnnotations() {}
    public static List<Note> page(String pageId) {
        if (!identity.equals(ClientCartographyState.identity())) { clear(); identity = ClientCartographyState.identity(); }
        return notes.values().stream().filter(note -> note.pageId().equals(pageId)).toList();
    }
    public static void save(String match, UUID id, String pageId, MapPoint point, String text) {
        if (!match.equals(ClientCartographyState.identity()) || !ClientGameState.inGame() || ClientCartographyState.preview()) return;
        page(pageId);
        if (text.isBlank()) notes.remove(id);
        else if (notes.containsKey(id) || notes.size() < 128) notes.put(id, new Note(id, pageId, point, text.substring(0, Math.min(120, text.length()))));
    }
    public static boolean full() { return notes.size() >= 128; }
    public static void clear() { identity = ""; notes.clear(); }
}
