package net.methanium.veiled.client.voice;

import de.maxhenkel.voicechat.api.events.ClientReceiveSoundEvent;
import java.lang.reflect.Proxy;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VoiceChannelRegistryTest {
    private static ClientReceiveSoundEvent.EntitySound event(UUID channel, UUID speaker) {
        return (ClientReceiveSoundEvent.EntitySound) Proxy.newProxyInstance(ClientReceiveSoundEvent.EntitySound.class.getClassLoader(),
            new Class<?>[]{ClientReceiveSoundEvent.EntitySound.class}, (ignored, method, arguments) -> switch (method.getName()) {
                case "getId" -> channel;
                case "getEntityId" -> speaker;
                case "getDistance" -> 30F;
                default -> throw new AssertionError("PCM must not be read: " + method.getName());
            });
    }

    @Test void channelIdentityIsIndependentAndReuseReplacesSpeaker() {
        var registry = new VoiceChannelRegistry();
        UUID channel = UUID.randomUUID(), first = UUID.randomUUID(), second = UUID.randomUUID();
        registry.observe(event(channel, first));
        assertEquals(first, registry.speaker(channel));
        assertNull(registry.speaker(first));
        registry.observe(event(channel, second));
        assertEquals(second, registry.speaker(channel));
        assertEquals(Set.of(second), registry.activeSpeakers());
        registry.forget(channel);
        assertNull(registry.speaker(channel));
        registry.observe(event(channel, second));
        registry.clear();
        assertNull(registry.speaker(channel));
    }

    @Test void staleChannelsAreRemoved() {
        var registry = new VoiceChannelRegistry();
        UUID channel = UUID.randomUUID(), speaker = UUID.randomUUID();
        registry.observe(event(channel, speaker));
        registry.prune(0);
        assertNull(registry.speaker(channel));
        assertTrue(registry.activeSpeakers().isEmpty());
    }
}
