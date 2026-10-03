package net.methanium.veiled.voice;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.ServerPlayer;
import de.maxhenkel.voicechat.api.events.*;
import net.methanium.veiled.acoustic.AcousticVoiceSnapshot;

class VeiledVoicechatPluginTest {
    @AfterEach void clearBridge() { VeiledVoiceRouting.clear(); }

    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
    private static VoicechatConnection connection(UUID id) {
        var player = proxy(ServerPlayer.class, (ignored, method, arguments) -> method.getName().equals("getUuid") ? id : null);
        return proxy(VoicechatConnection.class, (ignored, method, arguments) -> method.getName().equals("getPlayer") ? player : null);
    }
    private static Map<Class<?>, Consumer<?>> events() {
        Map<Class<?>, Consumer<?>> handlers = new HashMap<>();
        new VeiledVoicechatPlugin().registerEvents(new EventRegistration() {
            public <T extends Event> void registerEvent(Class<T> type, Consumer<T> handler, int priority) { handlers.put(type, handler); }
        });
        return handlers;
    }
    @SuppressWarnings("unchecked")
    private static <T> void deliver(Class<T> type, T event) { ((Consumer<T>) events().get(type)).accept(event); }

    private static boolean cancelled(UUID speaker, UUID listener, String source) {
        boolean[] cancelled = {false};
        var event = proxy(LocationalSoundPacketEvent.class, (ignored, method, arguments) -> switch (method.getName()) {
            case "getSenderConnection" -> connection(speaker);
            case "getReceiverConnection" -> connection(listener);
            case "getSource" -> source;
            case "cancel" -> { cancelled[0] = true; yield true; }
            default -> throw new AssertionError("Unexpected voice-thread access: " + method.getName());
        });
        deliver(LocationalSoundPacketEvent.class, event);
        return cancelled[0];
    }

    @Test void proximityIsFilteredPerListenerAndOtherPlayersKeepVanillaRouting() {
        UUID speaker = UUID.randomUUID(), listener = UUID.randomUUID(), outsider = UUID.randomUUID();
        VeiledVoiceRouting.publish(new AcousticVoiceSnapshot(Set.of(speaker, listener), Map.of(speaker, Set.of(listener))));
        assertFalse(cancelled(speaker, listener, SoundPacketEvent.SOURCE_PROXIMITY));
        assertTrue(cancelled(listener, speaker, SoundPacketEvent.SOURCE_PROXIMITY));
        assertTrue(cancelled(speaker, outsider, SoundPacketEvent.SOURCE_PROXIMITY));
        assertTrue(cancelled(outsider, listener, SoundPacketEvent.SOURCE_PROXIMITY));
        assertFalse(cancelled(outsider, UUID.randomUUID(), SoundPacketEvent.SOURCE_PROXIMITY));
        assertFalse(cancelled(speaker, outsider, SoundPacketEvent.SOURCE_PLUGIN));
    }
    @Test void participantDistanceIsThirtyAndNonparticipantDistanceIsUntouched() {
        UUID speaker = UUID.randomUUID();
        VeiledVoiceRouting.publish(new AcousticVoiceSnapshot(Set.of(speaker), Map.of()));
        for (UUID id : new UUID[]{speaker, UUID.randomUUID()}) {
            float[] distance = {48};
            var event = proxy(VoiceDistanceEvent.class, (ignored, method, arguments) -> switch (method.getName()) {
                case "getSenderConnection" -> connection(id);
                case "setDistance" -> { distance[0] = (float) arguments[0]; yield null; }
                default -> throw new AssertionError("Unexpected voice-thread access: " + method.getName());
            });
            deliver(VoiceDistanceEvent.class, event);
            assertEquals(id.equals(speaker) ? 30 : 48, distance[0]);
        }
    }
    @Test void claimedRosterCannotUseVanillaVoiceBeforeTheFirstAcousticTick() {
        UUID speaker = UUID.randomUUID(), listener = UUID.randomUUID();
        VeiledVoiceRouting.publish(new AcousticVoiceSnapshot(Set.of(speaker, listener), Map.of()));
        assertTrue(cancelled(speaker, listener, SoundPacketEvent.SOURCE_PROXIMITY));
        assertTrue(cancelled(listener, speaker, SoundPacketEvent.SOURCE_PROXIMITY));
    }
    @Test void snapshotCopiesNestedCollectionsAndClearRemovesRouting() {
        UUID speaker = UUID.randomUUID(), listener = UUID.randomUUID();
        var participants = new java.util.HashSet<>(Set.of(speaker, listener));
        var listeners = new java.util.HashSet<>(Set.of(listener));
        var snapshot = new AcousticVoiceSnapshot(participants, Map.of(speaker, listeners));
        participants.clear();
        listeners.clear();
        assertTrue(snapshot.canHear(speaker, listener));
        assertEquals(2, snapshot.participants().size());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.audible().get(speaker).clear());
        VeiledVoiceRouting.publish(snapshot);
        assertSame(snapshot, VeiledVoiceRouting.snapshot());
        VeiledVoiceRouting.clear();
        assertEquals(AcousticVoiceSnapshot.empty(), VeiledVoiceRouting.snapshot());
    }
}
