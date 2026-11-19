package net.methanium.veiled.infrastructure.voice.hosting;

import java.util.function.Consumer;
import de.maxhenkel.voicechat.api.events.ClientVoicechatInitializationEvent;

public final class ClientHostedVoiceBridge {
    private static volatile Consumer<ClientVoicechatInitializationEvent> listener=event -> {};
    private ClientHostedVoiceBridge() {}
    public static void install(Consumer<ClientVoicechatInitializationEvent> next) { listener=next; }
    public static void initializing(ClientVoicechatInitializationEvent event) { listener.accept(event); }
}
