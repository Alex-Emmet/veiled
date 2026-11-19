package net.methanium.veiled.client.observer;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.minecraft.client.gui.screens.Screen;

public final class ObserverReferenceNavigation {
    private record Scope(UUID room, UUID match, UUID association, UUID request) {}
    private static final Map<Screen, Scope> owners = new WeakHashMap<>();
    private ObserverReferenceNavigation() {}

    public static void register(Screen screen, UUID request) {
        var room = ClientRoomState.view();
        if (room != null && ClientAudienceState.observing())
            owners.put(screen, new Scope(room.roomEpoch(), ClientAudienceState.matchId(),
                ClientAudienceState.observerSessionId(), request));
    }
    public static void child(Screen back, Screen child) {
        var owner = owners.get(back);
        if (owner != null) owners.put(child, owner);
    }
    public static UUID request(Screen screen) {
        var owner = owners.get(screen);
        return owner == null ? null : owner.request();
    }
    public static UUID match(Screen screen) {
        var owner = owners.get(screen);
        return owner == null ? null : owner.match();
    }
    public static boolean authorized(Screen screen) {
        var owner = owners.get(screen);
        if (owner == null) return true;
        var room = ClientRoomState.view();
        return room != null && room.roomEpoch().equals(owner.room())
            && owner.match().equals(ClientAudienceState.matchId())
            && owner.association().equals(ClientAudienceState.observerSessionId())
            && ClientAudienceState.inObservedMatch();
    }
    public static void clear() { owners.clear(); }
}
