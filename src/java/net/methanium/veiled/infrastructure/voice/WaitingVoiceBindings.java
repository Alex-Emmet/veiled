package net.methanium.veiled.infrastructure.voice;

import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.events.PlayerConnectedEvent;
import java.util.*;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.hosting.HostedServerContexts;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class WaitingVoiceBindings {
    private static final Map<MinecraftServer, VoicechatServerApi> PENDING = new IdentityHashMap<>();
    private WaitingVoiceBindings() {}
    public static void connected(PlayerConnectedEvent event) {
        if (!(event.getConnection().getPlayer().getPlayer() instanceof ServerPlayer player)) return;
        var server = player.level().getServer();
        var context = HostedServerContexts.get(server);
        if (context == null) return;
        var api = event.getVoicechat();
        var captured = ServerRuntime.find(server);
        UUID epoch = captured == null ? null : captured.roomEpoch();
        server.execute(() -> {
            if (HostedServerContexts.get(server) != context || server.getPlayerList().getPlayer(player.getUUID()) != player) return;
            var manager = ServerRuntime.find(server);
            if (manager == null) { synchronized (PENDING) { PENDING.put(server, api); } return; }
            if (epoch != null && !epoch.equals(manager.roomEpoch())) return;
            manager.bindWaitingVoice(api);
        });
    }
    public static VoicechatServerApi take(MinecraftServer server) { synchronized (PENDING) { return PENDING.remove(server); } }
    public static void stopped(MinecraftServer server) { synchronized (PENDING) { PENDING.remove(server); } }
}
