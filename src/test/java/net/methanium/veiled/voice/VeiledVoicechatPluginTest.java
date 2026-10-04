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
    @AfterEach void clearBridge() {
        VeiledVoiceRouting.clear();
        VoiceModerationBridge.clear();
        ClientVoiceGainState.clear();
    }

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

    private static <T extends SoundPacketEvent<?>> boolean cancelled(Class<T> type, UUID speaker, UUID listener, String source) {
        boolean[] cancelled = {false};
        var event = proxy(type, (ignored, method, arguments) -> switch (method.getName()) {
            case "getSenderConnection" -> connection(speaker);
            case "getReceiverConnection" -> connection(listener);
            case "getSource" -> source;
            case "cancel" -> { cancelled[0] = true; yield true; }
            case "isCancelled" -> cancelled[0];
            case "isCancellable" -> true;
            default -> throw new AssertionError("Unexpected voice-thread access: " + method.getName());
        });
        deliver(type, event);
        return cancelled[0];
    }

    @Test void registersEveryRequiredVoiceEvent() {
        var handlers = events();
        assertTrue(handlers.containsKey(VoiceDistanceEvent.class));
        assertTrue(handlers.containsKey(MicrophonePacketEvent.class));
        assertTrue(handlers.containsKey(ClientReceiveSoundEvent.EntitySound.class));
        assertTrue(handlers.containsKey(EntitySoundPacketEvent.class));
        assertTrue(handlers.containsKey(LocationalSoundPacketEvent.class));
        assertTrue(handlers.containsKey(StaticSoundPacketEvent.class));
    }

    @Test void microphoneMuteWorksWithoutAnAcousticMatch() {
        UUID muted = UUID.randomUUID();
        VoiceModerationBridge.publish(new VoiceModerationSnapshot(Set.of(muted)));
        assertEquals(AcousticVoiceSnapshot.empty(), VeiledVoiceRouting.snapshot());
        for (UUID speaker : new UUID[]{muted, UUID.randomUUID(), null}) {
            boolean[] cancelled = {false};
            var event = proxy(MicrophonePacketEvent.class, (ignored, method, arguments) -> switch (method.getName()) {
                case "getSenderConnection" -> speaker == null ? null : connection(speaker);
                case "cancel" -> { cancelled[0] = true; yield true; }
                default -> throw new AssertionError("Unexpected voice-thread access: " + method.getName());
            });
            deliver(MicrophonePacketEvent.class, event);
            assertEquals(muted.equals(speaker), cancelled[0]);
        }
    }

    @Test void clientGainAmplifiesAndSaturatesDecodedSamples() {
        UUID speaker = UUID.randomUUID();
        ClientVoiceGainState.replace(Map.of(speaker, 2.0D));
        short[] input = {100, -100, 20_000, -20_000, 0};
        short[][] replacement = {null};
        var event = proxy(ClientReceiveSoundEvent.EntitySound.class, (ignored, method, arguments) -> switch (method.getName()) {
            case "getEntityId" -> speaker;
            case "getRawAudio" -> input;
            case "setRawAudio" -> { replacement[0] = (short[]) arguments[0]; yield null; }
            default -> throw new AssertionError("Unexpected audio-thread access: " + method.getName());
        });
        deliver(ClientReceiveSoundEvent.EntitySound.class, event);
        assertArrayEquals(new short[]{200, -200, Short.MAX_VALUE, Short.MIN_VALUE, 0}, replacement[0]);
        assertArrayEquals(new short[]{100, -100, 20_000, -20_000, 0}, input);
    }

    @Test void unityGainDoesNotReadOrReplaceAudio() {
        UUID speaker = UUID.randomUUID();
        for (Map<UUID, Double> gains : java.util.List.of(Map.<UUID, Double>of(), Map.of(speaker, 1.0D))) {
            ClientVoiceGainState.replace(gains);
            var event = proxy(ClientReceiveSoundEvent.EntitySound.class, (ignored, method, arguments) -> {
                if (method.getName().equals("getEntityId")) return speaker;
                throw new AssertionError("Unity gain must leave the audio path untouched: " + method.getName());
            });
            deliver(ClientReceiveSoundEvent.EntitySound.class, event);
        }
    }

    @Test void replacingGainSnapshotRemovesStaleEntries() {
        UUID speaker = UUID.randomUUID();
        var gains = new HashMap<>(Map.of(speaker, 2.0D));
        ClientVoiceGainState.replace(gains);
        gains.clear();
        assertEquals(2.0D, ClientVoiceGainState.gain(speaker));
        ClientVoiceGainState.replace(Map.of());
        assertEquals(1.0D, ClientVoiceGainState.gain(speaker));
    }

    @Test void entityProximityUsesAcousticSnapshot() {
        UUID speaker = UUID.randomUUID(), listener = UUID.randomUUID();
        VeiledVoiceRouting.publish(new AcousticVoiceSnapshot(Set.of(speaker, listener), Map.of(speaker, Set.of(listener))));
        assertFalse(cancelled(EntitySoundPacketEvent.class, speaker, listener, SoundPacketEvent.SOURCE_PROXIMITY));
        assertTrue(cancelled(EntitySoundPacketEvent.class, listener, speaker, SoundPacketEvent.SOURCE_PROXIMITY));
        assertEquals(2, VeiledVoiceRouting.metrics().entityProximityEvents());
        assertEquals(1, VeiledVoiceRouting.metrics().proximityAllowed());
        assertEquals(1, VeiledVoiceRouting.metrics().proximityCancelled());
    }
    @Test void matchParticipantsCannotBypassThroughOutsiders() {
        UUID participant = UUID.randomUUID(), outsider = UUID.randomUUID();
        VeiledVoiceRouting.publish(new AcousticVoiceSnapshot(Set.of(participant), Map.of()));
        assertTrue(cancelled(EntitySoundPacketEvent.class, participant, outsider, SoundPacketEvent.SOURCE_PROXIMITY));
        assertTrue(cancelled(EntitySoundPacketEvent.class, outsider, participant, SoundPacketEvent.SOURCE_PROXIMITY));
        assertFalse(cancelled(EntitySoundPacketEvent.class, outsider, UUID.randomUUID(), SoundPacketEvent.SOURCE_PROXIMITY));
    }
    @Test void locationalProximityAlsoUsesSnapshot() {
        UUID speaker = UUID.randomUUID(), listener = UUID.randomUUID();
        VeiledVoiceRouting.publish(new AcousticVoiceSnapshot(Set.of(speaker, listener), Map.of()));
        assertTrue(cancelled(LocationalSoundPacketEvent.class, speaker, listener, SoundPacketEvent.SOURCE_PROXIMITY));
        assertEquals(1, VeiledVoiceRouting.metrics().locationalProximityEvents());
    }
    @Test void groupAndSpectatorVoiceCannotBypassMatchAcoustics() {
        UUID speaker = UUID.randomUUID(), listener = UUID.randomUUID();
        VeiledVoiceRouting.publish(new AcousticVoiceSnapshot(Set.of(speaker, listener), Map.of(speaker, Set.of(listener))));
        assertTrue(cancelled(StaticSoundPacketEvent.class, speaker, listener, SoundPacketEvent.SOURCE_GROUP));
        assertTrue(cancelled(LocationalSoundPacketEvent.class, speaker, listener, SoundPacketEvent.SOURCE_SPECTATOR));
        for (String source : new String[]{SoundPacketEvent.SOURCE_GROUP, SoundPacketEvent.SOURCE_SPECTATOR}) {
            UUID outsider = UUID.randomUUID();
            assertTrue(cancelled(StaticSoundPacketEvent.class, speaker, outsider, source));
            assertTrue(cancelled(StaticSoundPacketEvent.class, outsider, listener, source));
            assertFalse(cancelled(StaticSoundPacketEvent.class, outsider, UUID.randomUUID(), source));
        }
        assertEquals(6, VeiledVoiceRouting.metrics().bypassCancelled());
    }
    @Test void pluginAudioIsNotArbitrarilyCancelled() {
        UUID speaker = UUID.randomUUID(), listener = UUID.randomUUID();
        VeiledVoiceRouting.publish(new AcousticVoiceSnapshot(Set.of(speaker, listener), Map.of()));
        assertFalse(cancelled(EntitySoundPacketEvent.class, speaker, listener, SoundPacketEvent.SOURCE_PLUGIN));
        assertEquals(1, VeiledVoiceRouting.metrics().unhandledMatchEvents());
        assertEquals(SoundPacketEvent.SOURCE_PLUGIN, VeiledVoiceRouting.metrics().lastUnhandledSource());
    }
    @Test void metricsResetAcrossMatchesButPluginRemainsRegistered() {
        UUID speaker = UUID.randomUUID(), listener = UUID.randomUUID();
        VeiledVoiceRouting.publish(new AcousticVoiceSnapshot(Set.of(speaker, listener), Map.of(speaker, Set.of(listener))));
        assertFalse(cancelled(EntitySoundPacketEvent.class, speaker, listener, SoundPacketEvent.SOURCE_PROXIMITY));
        assertTrue(cancelled(LocationalSoundPacketEvent.class, listener, speaker, SoundPacketEvent.SOURCE_PROXIMITY));
        assertFalse(cancelled(StaticSoundPacketEvent.class, speaker, listener, SoundPacketEvent.SOURCE_PROXIMITY));
        assertTrue(cancelled(StaticSoundPacketEvent.class, speaker, listener, SoundPacketEvent.SOURCE_GROUP));
        assertFalse(cancelled(EntitySoundPacketEvent.class, speaker, listener, null));
        assertEquals(new VoiceRoutingMetrics(true, 1, 1, 1, 2, 1, 1, 1, "null"), VeiledVoiceRouting.metrics());
        VeiledVoiceRouting.clear();
        assertEquals(new VoiceRoutingMetrics(true, 0, 0, 0, 0, 0, 0, 0, "none"), VeiledVoiceRouting.metrics());
        assertEquals(AcousticVoiceSnapshot.empty(), VeiledVoiceRouting.snapshot());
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
        assertTrue(cancelled(EntitySoundPacketEvent.class, speaker, listener, SoundPacketEvent.SOURCE_PROXIMITY));
        assertTrue(cancelled(EntitySoundPacketEvent.class, listener, speaker, SoundPacketEvent.SOURCE_PROXIMITY));
    }
    @Test void snapshotCopiesNestedCollectionsAndClearRemovesRouting() {
        events();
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
        assertTrue(VeiledVoiceRouting.metrics().pluginRegistered());
        assertEquals(new VoiceRoutingMetrics(true, 0, 0, 0, 0, 0, 0, 0, "none"), VeiledVoiceRouting.metrics());
    }
}
