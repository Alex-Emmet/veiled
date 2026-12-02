package net.methanium.veiled.infrastructure.voice;

import static net.methanium.veiled.infrastructure.voice.VeiledVoicechatPluginTest.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.events.*;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticEndpointSample;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSourceProfile;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceSnapshot;
import net.methanium.veiled.server.spatial.VoiceContributionSink;
import net.methanium.veiled.server.spatial.VoiceRoutingRegistry;
import net.methanium.veiled.spatial.SpatialContextId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

// Scoped decision matrix through the registered plugin callbacks.
class ScopedVoiceCallbackTest {
    private static final List<String> SOURCES = Arrays.asList(SoundPacketEvent.SOURCE_PROXIMITY, SoundPacketEvent.SOURCE_GROUP,
        SoundPacketEvent.SOURCE_SPECTATOR, SoundPacketEvent.SOURCE_PLUGIN, "third_party_voice", null);
    private static final List<Class<? extends SoundPacketEvent<?>>> PACKETS =
        List.of(EntitySoundPacketEvent.class, LocationalSoundPacketEvent.class, StaticSoundPacketEvent.class);
    private final VoiceRoutingRegistry registry = new VoiceRoutingRegistry(() -> true);

    @AfterEach void close() {
        registry.close();
        VeiledVoiceRouting.clear();
    }

    private static VoicechatConnection attach(VoiceRoutingRegistry target, UUID id, SpatialContextId context) {
        Object binding = new Object();
        target.attach(binding, id, context, context == null ? SpatialVoiceSnapshot.Status.UNMANAGED : SpatialVoiceSnapshot.Status.ACTIVE,
            SpatialVoiceSnapshot.Role.PARTICIPANT);
        return connection(id, binding);
    }
    private Map<UUID, Long> epochs() {
        var epochs = new java.util.HashMap<UUID, Long>();
        registry.snapshot().connections().values().forEach(endpoint -> epochs.put(endpoint.playerId(), endpoint.epoch()));
        return epochs;
    }
    private static boolean microphoneCancelled(VoicechatConnection sender) {
        boolean[] cancelled = {false};
        deliver(MicrophonePacketEvent.class, proxy(MicrophonePacketEvent.class, (ignored, method, arguments) -> switch (method.getName()) {
            case "getSenderConnection" -> sender;
            case "cancel" -> { cancelled[0] = true; yield true; }
            default -> throw new AssertionError("Unexpected voice-thread access: " + method.getName());
        }));
        return cancelled[0];
    }
    private static float distance(VoicechatConnection sender, boolean whispering) {
        float[] distance = {48};
        deliver(VoiceDistanceEvent.class, proxy(VoiceDistanceEvent.class, (ignored, method, arguments) -> switch (method.getName()) {
            case "getSenderConnection" -> sender;
            case "getPacket" -> proxy(de.maxhenkel.voicechat.api.packets.MicrophonePacket.class, (p, m, a) -> m.getName().equals("isWhispering") ? whispering : null);
            case "getDistance" -> distance[0];
            case "setDistance" -> { distance[0] = (float) arguments[0]; yield null; }
            default -> throw new AssertionError("Unexpected voice-thread access: " + method.getName());
        }));
        return distance[0];
    }
    private static boolean proximityCancelled(VoicechatConnection speaker, VoicechatConnection listener) {
        return scopedCancelled(EntitySoundPacketEvent.class, speaker, listener, SoundPacketEvent.SOURCE_PROXIMITY);
    }

    @Test void unmanagedMicrophoneSkipsContributionsAndKeepsModeration() {
        var context = SpatialContextId.create();
        var lease = registry.open(context);
        UUID id = UUID.randomUUID(), member = UUID.randomUUID();
        attach(registry, member, context);
        lease.sink().replace(new AcousticVoiceSnapshot(Set.of(member), Map.of()), epochs());
        var sender = attach(registry, id, null);
        assertFalse(assertDoesNotThrow(() -> microphoneCancelled(sender)));
        assertTrue(microphoneCancelled(connection(id, new Object())));
        registry.mute(Set.of(id));
        assertTrue(microphoneCancelled(sender));
    }

    @Test void unmanagedEndpointsPassThroughEveryCallback() {
        var sender = attach(registry, UUID.randomUUID(), null);
        var listener = attach(registry, UUID.randomUUID(), null);
        for (var type : PACKETS) for (String source : SOURCES) assertFalse(scopedCancelled(type, sender, listener, source));
        assertFalse(microphoneCancelled(sender));
        assertEquals(48, distance(sender, false));
        assertEquals(48, distance(sender, true));
    }

    @Test void missingEndpointDeniesEveryCallback() {
        UUID id = UUID.randomUUID();
        attach(registry, id, null);
        var stranger = connection(id, new Object());
        var listener = attach(registry, UUID.randomUUID(), null);
        for (var type : PACKETS) for (String source : SOURCES) {
            assertTrue(scopedCancelled(type, stranger, listener, source));
            assertTrue(scopedCancelled(type, listener, stranger, source));
        }
        assertTrue(microphoneCancelled(stranger));
        assertTrue(microphoneCancelled(null));
        assertEquals(0, distance(stranger, false));
        assertEquals(0, distance(null, false));
    }

    @Test void microphoneStaysOpenDuringAcousticRebuildWhileDeliveryWaits() {
        var context = SpatialContextId.create();
        var lease = registry.open(context);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        var sender = attach(registry, a, context);
        var listener = attach(registry, b, context);
        var epochs = epochs();
        var pending = Set.of(new AcousticSourceProfile(a, AcousticListeningProfile.PARTICIPANT));
        lease.sink().replace(new AcousticVoiceSnapshot(Set.of(a, b), Map.of(a, Set.of(b)), pending), epochs);
        assertFalse(microphoneCancelled(sender));
        assertTrue(proximityCancelled(sender, listener));
        lease.sink().replace(new AcousticVoiceSnapshot(Set.of(a, b), Map.of(a, Set.of(b))), epochs);
        assertFalse(microphoneCancelled(sender));
        assertFalse(proximityCancelled(sender, listener));
    }

    @Test void queuedDeliveryRejectsRevocationAndReplacementBeforeTheNextProjection() {
        var pair = new ManagedPair();
        var sink = pair.sink;
        var speaker = pair.speaker;
        var listener = pair.listener;
        var sample = new AcousticEndpointSample(1, System.nanoTime(), java.time.Duration.ofMinutes(1).toNanos());
        var permission = sink.permission();
        sink.replace(pair.acoustics, epochs(), permission, sample);
        for (var packet : PACKETS) assertFalse(scopedCancelled(packet, speaker, listener, SoundPacketEvent.SOURCE_PROXIMITY));

        registry.mute(Set.of(pair.speakerId));
        assertTrue(net.methanium.veiled.server.chat.ChatSpatialAudience.mayHear(registry.snapshot(),
            speaker.getPlayer().getPlayer(), listener.getPlayer().getPlayer()));
        for (var packet : PACKETS) assertTrue(scopedCancelled(packet, speaker, listener, SoundPacketEvent.SOURCE_PROXIMITY));
        registry.mute(Set.of());
        sink.replace(pair.acoustics, epochs(), permission, sample);
        assertTrue(proximityCancelled(speaker, listener));

        permission = sink.permission();
        sink.replace(pair.acoustics, epochs(), permission, sample);
        assertFalse(proximityCancelled(speaker, listener));
        var replacement = attach(registry, pair.listenerId, pair.context);
        sink.replace(pair.acoustics, epochs(), permission, sample);
        assertTrue(proximityCancelled(speaker, listener));
        assertTrue(proximityCancelled(speaker, replacement));

        sink.replace(pair.acoustics, epochs(), sink.permission(), sample);
        assertFalse(proximityCancelled(speaker, replacement));
        var observerBinding = speaker.getPlayer().getPlayer();
        registry.attach(observerBinding, pair.speakerId, pair.context, SpatialVoiceSnapshot.Status.ACTIVE, SpatialVoiceSnapshot.Role.OBSERVER);
        sink.replace(pair.acoustics, epochs(), sink.permission(), sample);
        assertTrue(proximityCancelled(speaker, replacement));
        var otherContext = SpatialContextId.create();
        registry.open(otherContext);
        registry.attach(observerBinding, pair.speakerId, otherContext, SpatialVoiceSnapshot.Status.ACTIVE, SpatialVoiceSnapshot.Role.PARTICIPANT);
        assertTrue(proximityCancelled(speaker, replacement));
    }

    @Test void anExpiredInstalledProjectionDeniesAllProximityPacketKinds() {
        var pair = new ManagedPair();
        long second = java.time.Duration.ofSeconds(1).toNanos();
        pair.sink.replace(pair.acoustics, epochs(), pair.sink.permission(), new AcousticEndpointSample(1, System.nanoTime() - second, second));
        for (var packet : PACKETS) assertTrue(scopedCancelled(packet, pair.speaker, pair.listener, SoundPacketEvent.SOURCE_PROXIMITY));
        assertFalse(microphoneCancelled(pair.speaker));
        assertEquals(0, distance(pair.speaker, false));
    }

    private final class ManagedPair {
        private final SpatialContextId context = SpatialContextId.create();
        private final VoiceContributionSink sink = registry.open(context).sink();
        private final UUID speakerId = UUID.randomUUID();
        private final UUID listenerId = UUID.randomUUID();
        private final VoicechatConnection speaker = attach(registry, speakerId, context);
        private final VoicechatConnection listener = attach(registry, listenerId, context);
        private final AcousticVoiceSnapshot acoustics =
            new AcousticVoiceSnapshot(Set.of(speakerId, listenerId), Map.of(speakerId, Set.of(listenerId)));
    }

    @Test void emptyDirectoryAfterServerRemovalDeniesEveryCallback() {
        var sender = attach(registry, UUID.randomUUID(), null);
        var listener = attach(registry, UUID.randomUUID(), null);
        assertFalse(proximityCancelled(sender, listener));
        registry.close();
        assertTrue(VeiledVoiceRouting.servers().isEmpty());
        for (String source : SOURCES) assertTrue(scopedCancelled(EntitySoundPacketEvent.class, sender, listener, source));
        assertTrue(microphoneCancelled(sender));
        assertEquals(0, distance(sender, false));
    }

    @Test void oldServerShutdownLeavesTheOverlappingNewServerRouting() {
        var next = new VoiceRoutingRegistry(() -> true);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        var oldSender = attach(registry, a, null);
        var oldListener = attach(registry, b, null);
        var newSender = attach(next, a, null);
        var newListener = attach(next, b, null);
        try {
            assertFalse(proximityCancelled(oldSender, oldListener));
            assertFalse(proximityCancelled(newSender, newListener));
            assertTrue(proximityCancelled(oldSender, newListener));
            registry.close();
            assertTrue(proximityCancelled(oldSender, oldListener));
            assertTrue(microphoneCancelled(oldSender));
            assertFalse(proximityCancelled(newSender, newListener));
            assertFalse(microphoneCancelled(newSender));
        } finally { next.close(); }
    }
}
