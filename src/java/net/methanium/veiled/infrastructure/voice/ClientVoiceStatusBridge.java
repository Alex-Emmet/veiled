package net.methanium.veiled.infrastructure.voice;

import de.maxhenkel.voicechat.api.VoicechatClientApi;
import java.util.UUID;

public final class ClientVoiceStatusBridge {
    private static volatile VoicechatClientApi api;
    private ClientVoiceStatusBridge() {}
    public static void initialize(VoicechatClientApi incoming) { api = incoming; }
    public record Status(boolean connected, boolean muted, boolean disabled, boolean talking, boolean pushToTalkPressed) {}
    public static Status local() {
        var client = api;
        return client == null ? new Status(false, true, true, false, false)
            : new Status(!client.isDisconnected(), client.isMuted(), client.isDisabled(), client.isTalking(), client.isPushToTalkKeyPressed());
    }
    public static String remoteState(UUID player) {
        var client = api;
        if (client == null || client.isDisconnected(player)) return "disconnected";
        if (client.isDisabled(player)) return "disabled";
        return client.isTalking(player) ? "talking" : "connected";
    }
}
