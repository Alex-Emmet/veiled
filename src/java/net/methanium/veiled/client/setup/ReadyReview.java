package net.methanium.veiled.client.setup;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.network.view.setup.room.ReadyState;
import net.methanium.veiled.network.view.setup.room.ReadyToken;
import net.methanium.veiled.network.view.setup.room.RoomPlayerView;
import net.methanium.veiled.network.view.setup.room.RoomView;

/** Remembers the map and rules a guest last agreed to, so the lobby can show what changed since. */
public final class ReadyReview {
    public record RuleChange(String setting, String before, String after) {}
    public record Changes(String map, List<RuleChange> rules) {
        public boolean isEmpty() { return map == null && rules.isEmpty(); }
    }
    private static ReadyToken accepted;
    private static boolean ready;
    private static Map<String, String> rules = Map.of();

    private ReadyReview() {}

    static void observe(RoomPlayerView own, RoomView room) {
        boolean wasReady = ready;
        ready = own != null && own.readiness() == ReadyState.READY;
        // A change can arrive before the guest stops being ready, so only a new Ready counts as agreeing.
        if (!ready || wasReady) return;
        accepted = room.readyToken();
        rules = values();
    }
    private static Map<String, String> values() {
        var settings = ClientBookReferenceState.settingsForMatch(null);
        var result = new HashMap<String, String>();
        if (settings != null) for (var entry : settings.entries()) result.put(entry.settingId(), entry.value());
        return Map.copyOf(result);
    }

    public static boolean everReady() { return accepted != null; }
    public static Changes changes() {
        var room = ClientRoomState.view();
        if (accepted == null || room == null) return new Changes(null, List.of());
        String current = room.privateRoom().map(view -> view.mapName()).orElse("");
        var changed = new ArrayList<RuleChange>();
        values().forEach((id, value) -> {
            String before = rules.get(id);
            if (before != null && !before.equals(value)) changed.add(new RuleChange(id, before, value));
        });
        changed.sort(java.util.Comparator.comparing(RuleChange::setting));
        return new Changes(accepted.selectionRevision() == room.selectionRevision() || current.isEmpty() ? null : current, List.copyOf(changed));
    }
    static void clear() {
        accepted = null;
        ready = false;
        rules = Map.of();
    }
}
