package net.methanium.veiled.server.presentation;

import net.methanium.veiled.server.*;

import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.network.chat.OutgoingChatMessage;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.level.ServerPlayer;

public final class ChatBroadcastProbe implements AutoCloseable {
    private static final ThreadLocal<ChatBroadcastProbe> active = new ThreadLocal<>();
    private PlayerChatMessage original;
    private OutgoingChatMessage outgoing;
    private final Map<ServerPlayer, OutgoingChatMessage> delivered = new IdentityHashMap<>();

    public ChatBroadcastProbe() {
        if (active.get() != null) throw new IllegalStateException("Chat probe already active");
        active.set(this);
    }

    public static OutgoingChatMessage created(PlayerChatMessage original, OutgoingChatMessage outgoing) {
        var probe = active.get();
        if (probe != null) { probe.original = original; probe.outgoing = outgoing; }
        return outgoing;
    }

    public static void delivered(ServerPlayer player, OutgoingChatMessage outgoing) {
        var probe = active.get();
        if (probe != null) probe.delivered.put(player, outgoing);
    }

    public PlayerChatMessage original() { return original; }
    public OutgoingChatMessage outgoing() { return outgoing; }
    public OutgoingChatMessage deliveredTo(ServerPlayer player) { return delivered.get(player); }
    @Override public void close() { active.remove(); }
}
