package net.methanium.veiled.client.session;

import net.methanium.veiled.client.*;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView;

public final class ClientHandState {
    private static final Map<UUID, HandState> STATES = new HashMap<>();

    private ClientHandState() {}

    public static HandState get(UUID playerId) {
        return STATES.getOrDefault(playerId, HandState.DOWN);
    }

    public static void set(UUID playerId, HandState state) {
        if (state == HandState.DOWN) STATES.remove(playerId);
        else STATES.put(playerId, state);
    }

    public static void reconcile(Iterable<PlayerPublicView> players) {
        for (PlayerPublicView player : players) set(player.id(), player.handState());
    }

    public static void clear() { STATES.clear(); }
}
