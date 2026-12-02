package net.methanium.veiled.client.session;

import net.methanium.veiled.client.*;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;

/** Local attempt ownership is independent of server epochs and consent generations. */
public final class ClientRoomSession {
    public enum Phase { CONNECTING, AWAITING_ROOM, PRIVATE_ROOM, ACTIVE_MATCH, CLOSING, CLOSED }
    public record Token(long generation) {}
    private static long generation;
    private static volatile Token token = new Token(0);
    private static volatile Connection connection;
    private static Object attempt;
    private static boolean privateIntent;
    private static Phase phase = Phase.CLOSED;

    private ClientRoomSession() {}

    public static Token begin(Object owner) {
        checkThread();
        token = new Token(++generation);
        connection = null;
        attempt = owner;
        privateIntent = true;
        phase = Phase.CONNECTING;
        ClientFeatureLifecycles.connectionClosed(Minecraft.getInstance());
        ClientFeatureLifecycles.connectionOpened();
        return token;
    }

    public static void bind(Connection source) {
        checkThread();
        if (source == connection) return;
        if (phase != Phase.CONNECTING || connection != null) {
            token = new Token(++generation);
            privateIntent = false;
            attempt = null;
            ClientFeatureLifecycles.connectionClosed(Minecraft.getInstance());
            ClientFeatureLifecycles.connectionOpened();
        }
        connection = source;
        phase = privateIntent ? Phase.AWAITING_ROOM : Phase.CONNECTING;
    }

    public static Token token(Connection source) { return source == connection ? token : null; }
    public static Token token() { return token; }
    public static Phase phase() { return phase; }
    public static boolean ownsAttempt(Token expected, Object owner) {
        return token.equals(expected) && attempt == owner && phase != Phase.CLOSING && phase != Phase.CLOSED;
    }
    public static boolean owns(Token expected, Connection source) {
        return expected != null && expected.equals(token) && source == connection
            && phase != Phase.CLOSING && phase != Phase.CLOSED;
    }
    public static boolean currentConnection(Connection source) { return source == connection; }

    public static void accept(RoomView view) {
        checkThread();
        if (view.mode() != WaitingMode.PRIVATE_ROOM) {
            privateIntent=false;
            phase=Phase.ACTIVE_MATCH;
            return;
        }
        privateIntent = true;
        phase = view.surface() == PlayerSurface.ACTIVE_PARTICIPANT || view.surface() == PlayerSurface.ACTIVE_OBSERVER
            ? Phase.ACTIVE_MATCH : Phase.PRIVATE_ROOM;
    }

    public static boolean requiresPresentation() {
        return privateIntent && (phase == Phase.PRIVATE_ROOM
            || phase == Phase.AWAITING_ROOM && Minecraft.getInstance().level != null);
    }

    public static void beginClosing(Token expected) {
        checkThread();
        if (!token.equals(expected)) return;
        phase = Phase.CLOSING;
        RoomNavigation.releaseTransientScreens();
    }

    public static boolean disconnected(Connection source) {
        checkThread();
        if (source != connection) return false;
        phase = Phase.CLOSED;
        connection = null;
        attempt = null;
        privateIntent = false;
        RoomNavigation.clear();
        return true;
    }

    static void checkThread() {
        if (!Minecraft.getInstance().isSameThread()) throw new IllegalStateException("Room session requires the client thread");
    }
}
