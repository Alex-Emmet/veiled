package net.methanium.veiled.infrastructure.voice;

import de.maxhenkel.voicechat.api.events.ClientReceiveSoundEvent;
import de.maxhenkel.voicechat.api.events.OpenALSoundEvent;
import java.util.Objects;
import java.util.UUID;

/** No Minecraft client types may cross this common-source boundary. */
public final class ClientVoiceEventBridge {
    public interface Listener {
        void onEntitySound(ClientReceiveSoundEvent.EntitySound event);
        void onOpenALSound(OpenALSoundEvent.Post event);
        default void onNonEntitySound(java.util.UUID channel) {}
        default void onLocationalSound(ClientReceiveSoundEvent.LocationalSound event) { onNonEntitySound(event.getId()); }
        default void onConnectionChanged(boolean connected) {}
        default void onAudioReset() {}
        default void onSourceClosed(int source, UUID channel) {}
    }

    private static final Listener NOOP = new Listener() {
        public void onEntitySound(ClientReceiveSoundEvent.EntitySound event) {}
        public void onOpenALSound(OpenALSoundEvent.Post event) {}
    };
    private static volatile Listener listener = NOOP;

    private ClientVoiceEventBridge() {}
    public static void install(Listener replacement) { listener = Objects.requireNonNull(replacement); }
    public static void uninstall() { listener = NOOP; }
    public static void entitySound(ClientReceiveSoundEvent.EntitySound event) { listener.onEntitySound(event); }
    public static void openALSound(OpenALSoundEvent.Post event) { listener.onOpenALSound(event); }
    public static void nonEntitySound(ClientReceiveSoundEvent event) {
        if (event instanceof ClientReceiveSoundEvent.LocationalSound location) listener.onLocationalSound(location);
        else listener.onNonEntitySound(event.getId());
    }
    public static void connectionChanged(boolean connected) { listener.onConnectionChanged(connected); }
    public static void audioReset() { listener.onAudioReset(); }
    public static void sourceClosed(int source, UUID channel) { listener.onSourceClosed(source, channel); }
}
