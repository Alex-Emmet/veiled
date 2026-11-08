package net.methanium.veiled.voice;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.util.List;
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
        VeiledVoiceRouting.clearRoom(VeiledVoiceRouting.routingSnapshot().room().epoch());
        VeiledVoiceRouting.clear();
        VoiceModerationBridge.clear();
        ClientVoiceGainState.clear();
        ClientVoiceEventBridge.uninstall();
    }

    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
    private static VoicechatConnection connection(UUID id) {
        return connection(id, null);
    }
    private static VoicechatConnection connection(UUID id, Object binding) {
        return connection(id, binding, null);
    }
    private static VoicechatConnection connection(UUID id, Object binding, UUID groupId) {
        var player = proxy(ServerPlayer.class, (ignored, method, arguments) -> switch (method.getName()) {
            case "getUuid" -> id;
            case "getPlayer" -> binding;
            default -> throw new AssertionError("Unexpected voice-thread player access: " + method.getName());
        });
        var group = groupId == null ? null : proxy(de.maxhenkel.voicechat.api.Group.class,
            (ignored, method, arguments) -> method.getName().equals("getId") ? groupId : null);
        return proxy(VoicechatConnection.class, (ignored, method, arguments) -> switch (method.getName()) {
            case "getPlayer" -> player;
            case "getGroup" -> group;
            default -> null;
        });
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
        return scopedCancelled(type, speaker == null ? null : connection(speaker), listener == null ? null : connection(listener), source);
    }
    private static <T extends SoundPacketEvent<?>> boolean scopedCancelled(Class<T> type, VoicechatConnection speaker, VoicechatConnection listener, String source) {
        boolean[] cancelled = {false};
        var event = proxy(type, (ignored, method, arguments) -> switch (method.getName()) {
            case "getSenderConnection" -> speaker;
            case "getReceiverConnection" -> listener;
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
        assertTrue(handlers.containsKey(VoicechatServerStartingEvent.class));
        assertTrue(handlers.containsKey(VoicechatServerStoppedEvent.class));
        assertTrue(handlers.containsKey(ClientVoicechatInitializationEvent.class));
        assertTrue(handlers.containsKey(JoinGroupEvent.class));
        assertTrue(handlers.containsKey(PlayerConnectedEvent.class));
        assertTrue(handlers.containsKey(VoiceDistanceEvent.class));
        assertTrue(handlers.containsKey(MicrophonePacketEvent.class));
        assertTrue(handlers.containsKey(ClientReceiveSoundEvent.EntitySound.class));
        assertTrue(handlers.containsKey(ClientReceiveSoundEvent.LocationalSound.class));
        assertTrue(handlers.containsKey(ClientReceiveSoundEvent.StaticSound.class));
        assertTrue(handlers.containsKey(OpenALSoundEvent.Post.class));
        assertTrue(handlers.containsKey(ClientVoicechatConnectionEvent.class));
        assertTrue(handlers.containsKey(EntitySoundPacketEvent.class));
        assertTrue(handlers.containsKey(LocationalSoundPacketEvent.class));
        assertTrue(handlers.containsKey(StaticSoundPacketEvent.class));
    }

    @Test void scopedCallbacksKeepLobbyAndMatchIsolatedAcrossReleaseAndReconnect() {
        var registry = new net.methanium.veiled.server.spatial.VoiceRoutingRegistry(() -> true);
        var lobby = net.methanium.veiled.spatial.SpatialContextId.create();
        var match = net.methanium.veiled.spatial.SpatialContextId.create();
        var lobbyLease = registry.open(lobby); var matchLease = registry.open(match);
        Object a = new Object(), b = new Object(), c = new Object(), d = new Object();
        var aid = UUID.randomUUID(); var bid = UUID.randomUUID(); var cid = UUID.randomUUID(); var did = UUID.randomUUID();
        var status = SpatialVoiceSnapshot.Status.ACTIVE; var role = SpatialVoiceSnapshot.Role.PARTICIPANT;
        long ae = registry.attach(a, aid, lobby, status, role), be = registry.attach(b, bid, lobby, status, role);
        long ce = registry.attach(c, cid, match, status, role), de = registry.attach(d, did, match, status, role);
        lobbyLease.sink().replace(new AcousticVoiceSnapshot(Set.of(aid, bid), Map.of(aid, Set.of(bid))), Map.of(aid, ae, bid, be));
        matchLease.sink().replace(new AcousticVoiceSnapshot(Set.of(cid, did), Map.of(cid, Set.of(did))), Map.of(cid, ce, did, de));
        var ac = connection(aid, a); var bc = connection(bid, b); var cc = connection(cid, c); var dc = connection(did, d);
        try {
            for (var type : List.of(EntitySoundPacketEvent.class, LocationalSoundPacketEvent.class, StaticSoundPacketEvent.class)) {
                assertFalse(scopedCancelled(type, ac, bc, SoundPacketEvent.SOURCE_PROXIMITY));
                assertFalse(scopedCancelled(type, cc, dc, SoundPacketEvent.SOURCE_PROXIMITY));
                assertTrue(scopedCancelled(type, ac, dc, SoundPacketEvent.SOURCE_PROXIMITY));
                for (var source : new String[]{SoundPacketEvent.SOURCE_GROUP, SoundPacketEvent.SOURCE_SPECTATOR, SoundPacketEvent.SOURCE_PLUGIN, null})
                    assertTrue(scopedCancelled(type, ac, bc, source));
            }
            lobbyLease.close();
            assertTrue(scopedCancelled(EntitySoundPacketEvent.class, ac, bc, SoundPacketEvent.SOURCE_PROXIMITY));
            assertFalse(scopedCancelled(EntitySoundPacketEvent.class, cc, dc, SoundPacketEvent.SOURCE_PROXIMITY));
            var newConnection = new Object();
            ce = registry.attach(newConnection, cid, match, status, role);
            matchLease.sink().replace(new AcousticVoiceSnapshot(Set.of(cid, did), Map.of(cid, Set.of(did))), Map.of(cid, ce, did, de));
            assertTrue(scopedCancelled(EntitySoundPacketEvent.class, cc, dc, SoundPacketEvent.SOURCE_PROXIMITY));
            assertFalse(scopedCancelled(EntitySoundPacketEvent.class, connection(cid, newConnection), dc, SoundPacketEvent.SOURCE_PROXIMITY));
            assertTrue(scopedCancelled(EntitySoundPacketEvent.class, null, dc, SoundPacketEvent.SOURCE_PROXIMITY));
        } finally { registry.close(); }
    }

    @Test void waitingVoiceRequiresBothManagedMembershipsAndGroupSource() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), active = UUID.randomUUID(), observer = UUID.randomUUID();
        UUID group = UUID.randomUUID();
        var room = new RoomVoiceRoutingSnapshot(UUID.randomUUID(), group, Set.of(a, b), Set.of(active, observer), false, new Object());
        assertEquals(RoomVoiceRoutingSnapshot.Decision.ALLOW, room.route(a, b, "group", group, group));
        assertEquals(RoomVoiceRoutingSnapshot.Decision.DENY, room.route(a, b, "other", group, group));
        assertEquals(RoomVoiceRoutingSnapshot.Decision.DENY, room.route(a, b, "group", group, UUID.randomUUID()));
        assertEquals(RoomVoiceRoutingSnapshot.Decision.DENY, room.route(a, active, "group", group, group));
        assertEquals(RoomVoiceRoutingSnapshot.Decision.DENY, room.route(active, a, "group", group, group));
        assertEquals(RoomVoiceRoutingSnapshot.Decision.DENY, room.route(null, b, "group", group, group));
        assertEquals(RoomVoiceRoutingSnapshot.Decision.DENY, room.route(UUID.randomUUID(), b, "group", group, group));
        assertEquals(RoomVoiceRoutingSnapshot.Decision.DELEGATE, room.route(active, observer, "other", null, null));
        var closing = new RoomVoiceRoutingSnapshot(room.epoch(), group, room.waiting(), room.matchAssociated(), true, room.apiIdentity());
        assertEquals(RoomVoiceRoutingSnapshot.Decision.DENY, closing.route(a, b, "group", group, group));
    }

    @Test void scopedPrivateWaitingVoiceRequiresCurrentConnectionsAndTheOwnedGroup() {
        var registry = new net.methanium.veiled.server.spatial.VoiceRoutingRegistry(() -> true);
        var a = UUID.randomUUID(); var b = UUID.randomUUID(); var group = UUID.randomUUID();
        var first = new Object(); var second = new Object();
        registry.attach(first, a, null, SpatialVoiceSnapshot.Status.UNMANAGED, SpatialVoiceSnapshot.Role.PARTICIPANT);
        registry.attach(second, b, null, SpatialVoiceSnapshot.Status.UNMANAGED, SpatialVoiceSnapshot.Role.PARTICIPANT);
        registry.room(new RoomVoiceRoutingSnapshot(UUID.randomUUID(), group, Set.of(a, b), Set.of(), false, new Object()));
        try {
            var sender = connection(a, first, group); var listener = connection(b, second, group);
            assertFalse(scopedCancelled(StaticSoundPacketEvent.class, sender, listener, SoundPacketEvent.SOURCE_GROUP));
            assertTrue(scopedCancelled(EntitySoundPacketEvent.class, sender, listener, SoundPacketEvent.SOURCE_PROXIMITY));
            assertTrue(scopedCancelled(StaticSoundPacketEvent.class, connection(a, new Object(), group), listener, SoundPacketEvent.SOURCE_GROUP));
            assertTrue(scopedCancelled(StaticSoundPacketEvent.class, connection(a, first, UUID.randomUUID()), listener, SoundPacketEvent.SOURCE_GROUP));
            registry.attach(first, a, null, SpatialVoiceSnapshot.Status.TRANSITIONING, SpatialVoiceSnapshot.Role.PARTICIPANT);
            assertTrue(scopedCancelled(StaticSoundPacketEvent.class, sender, listener, SoundPacketEvent.SOURCE_GROUP));
        } finally { registry.close(); }
    }

    @Test void roomAndMatchPublishersPreserveEachOthersOwnership() {
        UUID epoch = UUID.randomUUID(), a = UUID.randomUUID(), b = UUID.randomUUID();
        var room = new RoomVoiceRoutingSnapshot(epoch, UUID.randomUUID(), Set.of(a), Set.of(b), false, new Object());
        VeiledVoiceRouting.publishRoom(room);
        VeiledVoiceRouting.publish(new AcousticVoiceSnapshot(Set.of(a, b), Map.of(a, Set.of(b))));
        assertSame(room, VeiledVoiceRouting.routingSnapshot().room());
        var match = VeiledVoiceRouting.snapshot();
        VeiledVoiceRouting.publishRoom(room);
        assertSame(match, VeiledVoiceRouting.snapshot());
        VeiledVoiceRouting.clearRoom(UUID.randomUUID());
        assertSame(room, VeiledVoiceRouting.routingSnapshot().room());
        VeiledVoiceRouting.clear();
        assertSame(room, VeiledVoiceRouting.routingSnapshot().room());
    }

    @Test void privateRoomRejectsForeignGroupCreationAndJoin() {
        UUID waiting = UUID.randomUUID(), groupId = UUID.randomUUID();
        var api = proxy(de.maxhenkel.voicechat.api.VoicechatServerApi.class, (p, m, a) -> null);
        VeiledVoiceRouting.publishRoom(new RoomVoiceRoutingSnapshot(UUID.randomUUID(), groupId, Set.of(waiting), Set.of(), false, api));
        for (boolean owned : List.of(false, true)) {
            var group = proxy(de.maxhenkel.voicechat.api.Group.class, (p, m, a) -> m.getName().equals("getId") ? owned ? groupId : UUID.randomUUID() : null);
            boolean[] rejected = {false};
            deliver(CreateGroupEvent.class, proxy(CreateGroupEvent.class, (p, m, a) -> switch (m.getName()) {
                case "getConnection" -> null;
                case "getGroup" -> group;
                case "getVoicechat" -> api;
                case "cancel" -> { rejected[0] = true; yield true; }
                default -> throw new AssertionError(m.getName());
            }));
            assertEquals(!owned, rejected[0]);
            rejected[0] = false;
            deliver(JoinGroupEvent.class, proxy(JoinGroupEvent.class, (p, m, a) -> switch (m.getName()) {
                case "getConnection" -> connection(waiting);
                case "getGroup" -> group;
                case "cancel" -> { rejected[0] = true; yield true; }
                default -> throw new AssertionError(m.getName());
            }));
            assertEquals(!owned, rejected[0]);
        }
    }

    @Test void microphoneMuteWorksWithoutAnAcousticMatch() {
        UUID muted = UUID.randomUUID();
        VoiceModerationBridge.publish(new VoiceModerationSnapshot(Set.of(muted)));
        assertEquals(MatchVoiceRoutingSnapshot.empty(), VeiledVoiceRouting.snapshot());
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

    @Test void clientGainLeavesDecodedSamplesUntouchedAndForwardsEvents() {
        UUID speaker = UUID.randomUUID();
        ClientVoiceGainState.replace(Map.of(speaker, 2.0D));
        short[] input = {100, -100, 20_000, -20_000, 0};
        short[][] replacement = {null};
        Object[] received = {null};
        ClientVoiceEventBridge.install(new ClientVoiceEventBridge.Listener() {
            public void onEntitySound(ClientReceiveSoundEvent.EntitySound event) { received[0] = event; }
            public void onOpenALSound(OpenALSoundEvent.Post event) {}
        });
        var event = proxy(ClientReceiveSoundEvent.EntitySound.class, (ignored, method, arguments) -> switch (method.getName()) {
            case "getEntityId" -> speaker;
            case "getRawAudio" -> input;
            case "setRawAudio" -> { replacement[0] = (short[]) arguments[0]; yield null; }
            default -> throw new AssertionError("Unexpected audio-thread access: " + method.getName());
        });
        deliver(ClientReceiveSoundEvent.EntitySound.class, event);
        assertSame(event, received[0]);
        assertNull(replacement[0]);
        assertArrayEquals(new short[]{100, -100, 20_000, -20_000, 0}, input);
    }

    @Test void forwardsConnectionAndOpenAlEventsWithoutMinecraftClientTypes() {
        boolean[] connected = {true};
        Object[] received = {null};
        ClientVoiceEventBridge.install(new ClientVoiceEventBridge.Listener() {
            public void onEntitySound(ClientReceiveSoundEvent.EntitySound event) {}
            public void onOpenALSound(OpenALSoundEvent.Post event) { received[0] = event; }
            public void onConnectionChanged(boolean value) { connected[0] = value; }
        });
        var sound = proxy(OpenALSoundEvent.Post.class, (ignored, method, arguments) -> null);
        deliver(OpenALSoundEvent.Post.class, sound);
        assertSame(sound, received[0]);
        deliver(ClientVoicechatConnectionEvent.class, proxy(ClientVoicechatConnectionEvent.class,
            (ignored, method, arguments) -> false));
        assertFalse(connected[0]);
        ClientVoiceEventBridge.uninstall();
        assertDoesNotThrow(() -> deliver(OpenALSoundEvent.Post.class, sound));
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
    @Test void pluginAudioCannotBypassMatchAcoustics() {
        UUID speaker = UUID.randomUUID(), listener = UUID.randomUUID();
        VeiledVoiceRouting.publish(new AcousticVoiceSnapshot(Set.of(speaker, listener), Map.of()));
        assertTrue(cancelled(EntitySoundPacketEvent.class, speaker, listener, SoundPacketEvent.SOURCE_PLUGIN));
        assertEquals(1, VeiledVoiceRouting.metrics().unknownMatchSourceCancelled());
        assertEquals(SoundPacketEvent.SOURCE_PLUGIN, VeiledVoiceRouting.metrics().lastUnknownMatchSource());
    }
    @Test void ordinaryObserversCannotTransmitFromAnySource() {
        UUID observer = UUID.randomUUID(), participant = UUID.randomUUID();
        VeiledVoiceRouting.publish(new MatchVoiceRoutingSnapshot(Set.of(participant), Set.of(observer), Set.of(),
            Map.of(observer, Set.of(participant)), Set.of()));
        String[] sources = {SoundPacketEvent.SOURCE_PROXIMITY, SoundPacketEvent.SOURCE_GROUP,
            SoundPacketEvent.SOURCE_SPECTATOR, SoundPacketEvent.SOURCE_PLUGIN, "third_party_voice", null};
        for (var type : List.of(EntitySoundPacketEvent.class, LocationalSoundPacketEvent.class, StaticSoundPacketEvent.class)) {
            for (String source : sources) {
                for (UUID listener : new UUID[]{participant, UUID.randomUUID(), null}) {
                    assertTrue(cancelled(type, observer, listener, source), "Observer audio escaped via " + source);
                }
            }
        }
    }
    @Test void unknownMatchSourcesFailClosed() {
        UUID participant = UUID.randomUUID(), observer = UUID.randomUUID(), admin = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        VeiledVoiceRouting.publish(new MatchVoiceRoutingSnapshot(Set.of(participant), Set.of(observer), Set.of(admin),
            Map.of(), Set.of()));
        for (var type : List.of(EntitySoundPacketEvent.class, LocationalSoundPacketEvent.class, StaticSoundPacketEvent.class)) {
            for (String source : new String[]{SoundPacketEvent.SOURCE_PLUGIN, "third_party_voice", null}) {
                for (UUID associated : Set.of(participant, observer, admin)) {
                    assertTrue(cancelled(type, associated, outsider, source));
                    assertTrue(cancelled(type, outsider, associated, source));
                }
                assertFalse(cancelled(type, outsider, UUID.randomUUID(), source));
            }
        }
    }
    @Test void missingAttributionCannotBypassMatchProtection() {
        UUID participant = UUID.randomUUID(), observer = UUID.randomUUID(), admin = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        VeiledVoiceRouting.publish(new MatchVoiceRoutingSnapshot(Set.of(participant), Set.of(observer), Set.of(admin),
            Map.of(), Set.of()));
        String[] sources = {SoundPacketEvent.SOURCE_PROXIMITY, SoundPacketEvent.SOURCE_GROUP,
            SoundPacketEvent.SOURCE_SPECTATOR, SoundPacketEvent.SOURCE_PLUGIN, "third_party_voice", null};
        for (var type : List.of(EntitySoundPacketEvent.class, LocationalSoundPacketEvent.class, StaticSoundPacketEvent.class)) {
            for (String source : sources) {
                for (UUID associated : Set.of(participant, observer, admin)) {
                    assertTrue(cancelled(type, associated, null, source));
                    assertTrue(cancelled(type, null, associated, source));
                }
                assertFalse(cancelled(type, outsider, null, source));
                assertFalse(cancelled(type, null, outsider, source));
                assertFalse(cancelled(type, null, null, source));
            }
        }
    }
    @Test void metricsResetAcrossMatchesButPluginRemainsRegistered() {
        UUID speaker = UUID.randomUUID(), listener = UUID.randomUUID();
        VeiledVoiceRouting.publish(new AcousticVoiceSnapshot(Set.of(speaker, listener), Map.of(speaker, Set.of(listener))));
        assertFalse(cancelled(EntitySoundPacketEvent.class, speaker, listener, SoundPacketEvent.SOURCE_PROXIMITY));
        assertTrue(cancelled(LocationalSoundPacketEvent.class, listener, speaker, SoundPacketEvent.SOURCE_PROXIMITY));
        assertFalse(cancelled(StaticSoundPacketEvent.class, speaker, listener, SoundPacketEvent.SOURCE_PROXIMITY));
        assertTrue(cancelled(StaticSoundPacketEvent.class, speaker, listener, SoundPacketEvent.SOURCE_GROUP));
        assertTrue(cancelled(EntitySoundPacketEvent.class, speaker, listener, null));
        assertEquals(new VoiceRoutingMetrics(true, 1, 1, 1, 2, 1, 1, 1, "null"), VeiledVoiceRouting.metrics());
        VeiledVoiceRouting.clear();
        assertEquals(new VoiceRoutingMetrics(true, 0, 0, 0, 0, 0, 0, 0, "none"), VeiledVoiceRouting.metrics());
        assertEquals(MatchVoiceRoutingSnapshot.empty(), VeiledVoiceRouting.snapshot());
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
        assertEquals(snapshot.participants(), VeiledVoiceRouting.snapshot().participants());
        assertEquals(snapshot.audible(), VeiledVoiceRouting.snapshot().audible());
        VeiledVoiceRouting.clear();
        assertEquals(MatchVoiceRoutingSnapshot.empty(), VeiledVoiceRouting.snapshot());
        assertTrue(VeiledVoiceRouting.metrics().pluginRegistered());
        assertEquals(new VoiceRoutingMetrics(true, 0, 0, 0, 0, 0, 0, 0, "none"), VeiledVoiceRouting.metrics());
    }

    @Test void observersReceiveSpatialVoiceButOnlyAdministratorsTransmit() {
        UUID living = UUID.randomUUID(), ghost = UUID.randomUUID(), observer = UUID.randomUUID(), admin = UUID.randomUUID();
        UUID lobby = UUID.randomUUID();
        var listeners = Set.of(living, ghost, observer, admin);
        VeiledVoiceRouting.publish(new MatchVoiceRoutingSnapshot(Set.of(living, ghost), Set.of(observer), Set.of(admin),
            Map.of(living, listeners, ghost, listeners, admin, listeners, observer, listeners), Set.of()));
        for (var type : java.util.List.of(EntitySoundPacketEvent.class, LocationalSoundPacketEvent.class, StaticSoundPacketEvent.class)) {
            for (UUID speaker : Set.of(living, ghost, admin)) for (UUID listener : listeners)
                assertFalse(cancelled(type, speaker, listener, SoundPacketEvent.SOURCE_PROXIMITY));
            for (UUID listener : listeners) assertTrue(cancelled(type, observer, listener, SoundPacketEvent.SOURCE_PROXIMITY));
            assertTrue(cancelled(type, admin, lobby, SoundPacketEvent.SOURCE_PROXIMITY));
            assertTrue(cancelled(type, lobby, observer, SoundPacketEvent.SOURCE_PROXIMITY));
            for (String source : Set.of(SoundPacketEvent.SOURCE_GROUP, SoundPacketEvent.SOURCE_SPECTATOR)) {
                assertTrue(cancelled(type, admin, observer, source));
                assertTrue(cancelled(type, observer, lobby, source));
                assertTrue(cancelled(type, lobby, admin, source));
            }
        }
        // Microphone authorization remains safe even without a freshly published moderation set.
        for (UUID speaker : listeners) {
            boolean[] cancelled = {false};
            deliver(MicrophonePacketEvent.class, proxy(MicrophonePacketEvent.class, (ignored, method, args) -> switch (method.getName()) {
                case "getSenderConnection" -> connection(speaker);
                case "cancel" -> { cancelled[0] = true; yield true; }
                default -> throw new AssertionError("Unexpected voice-thread access: " + method.getName());
            }));
            assertEquals(speaker.equals(observer), cancelled[0]);
        }
        VoiceModerationBridge.publish(new VoiceModerationSnapshot(Set.of(admin)));
        assertTrue(VoiceModerationBridge.snapshot().muted(admin));
    }

    @Test void pendingFieldsAndModeChangesRevokeOldObserverRoutes() {
        UUID speaker = UUID.randomUUID(), observer = UUID.randomUUID();
        var audible = new HashMap<UUID, Set<UUID>>();
        var listeners = new java.util.HashSet<>(Set.of(observer));
        audible.put(speaker, listeners);
        var snapshot = new MatchVoiceRoutingSnapshot(Set.of(speaker), Set.of(observer), Set.of(), audible, Set.of(speaker));
        listeners.clear(); audible.clear();
        assertEquals(Set.of(observer), snapshot.audible().get(speaker));
        assertFalse(snapshot.canTransmit(speaker, observer));
        VeiledVoiceRouting.publish(new MatchVoiceRoutingSnapshot(Set.of(speaker), Set.of(observer), Set.of(),
            Map.of(speaker, Set.of(observer)), Set.of()));
        assertTrue(VeiledVoiceRouting.snapshot().canTransmit(speaker, observer));
        VeiledVoiceRouting.associateObservers(java.util.List.of());
        assertFalse(VeiledVoiceRouting.snapshot().associatedWithMatch(observer));
        assertFalse(VeiledVoiceRouting.snapshot().canTransmit(speaker, observer));
    }
}
