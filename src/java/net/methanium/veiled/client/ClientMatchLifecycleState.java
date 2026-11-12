package net.methanium.veiled.client;

import net.methanium.veiled.network.payload.match.MatchClientLifecycle;
import net.methanium.veiled.network.payload.match.MatchLifecyclePayload;

public final class ClientMatchLifecycleState {
    private static MatchLifecyclePayload current;

    private ClientMatchLifecycleState() {}

    public static boolean update(MatchLifecyclePayload next) {
        if (current != null && next.revision() <= current.revision()) return false;
        current = next;
        return true;
    }

    public static MatchLifecyclePayload current() { return current; }

    public static boolean returningToLobby() {
        return current != null && current.lifecycle() == MatchClientLifecycle.RETURNING_TO_LOBBY;
    }

    public static void clear() { current = null; }
}
