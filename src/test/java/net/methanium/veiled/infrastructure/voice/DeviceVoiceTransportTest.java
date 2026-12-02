package net.methanium.veiled.infrastructure.voice;

import static net.methanium.veiled.infrastructure.voice.VeiledVoicechatPluginTest.proxy;
import static org.junit.jupiter.api.Assertions.*;

import de.maxhenkel.voicechat.api.Position;
import de.maxhenkel.voicechat.api.ServerPlayer;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.config.ConfigAccessor;
import de.maxhenkel.voicechat.api.events.Event;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.LocationalSoundPacketEvent;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.events.PlayerConnectedEvent;
import de.maxhenkel.voicechat.api.events.PlayerDisconnectedEvent;
import de.maxhenkel.voicechat.api.events.SoundPacketEvent;
import de.maxhenkel.voicechat.api.events.StaticSoundPacketEvent;
import de.maxhenkel.voicechat.api.packets.ConvertablePacket;
import de.maxhenkel.voicechat.api.packets.LocationalSoundPacket;
import de.maxhenkel.voicechat.api.packets.MicrophonePacket;
import de.maxhenkel.voicechat.api.packets.SoundPacket;
import de.maxhenkel.voicechat.api.packets.StaticSoundPacket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceSnapshot;
import net.methanium.veiled.infrastructure.voice.DeviceVoiceRouting.CaptureBuffer;
import net.methanium.veiled.infrastructure.voice.DeviceVoiceRouting.Route;
import net.methanium.veiled.infrastructure.voice.DeviceVoiceRouting.Snapshot;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Role;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Status;
import net.methanium.veiled.server.spatial.VoiceContributionLease;
import net.methanium.veiled.server.spatial.VoiceRoutingRegistry;
import net.methanium.veiled.spatial.SpatialContextId;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class DeviceVoiceTransportTest {
    private static final Map<Class<?>, Consumer<?>> HANDLERS = registeredHandlers();

    private record Person(UUID id, Object binding, VoicechatConnection voice) {}
    private record Delivery(VoicechatConnection listener, SoundPacket packet, boolean cancelled, boolean forgedPacketCancelled) {}

    private final UUID match = UUID.randomUUID();
    private final VoiceRoutingRegistry directory = new VoiceRoutingRegistry(() -> true);
    private final UUID server = directory.snapshot().serverId();
    private final SpatialContextId context = SpatialContextId.create();
    private final VoiceContributionLease contribution = directory.open(context);
    private final Map<UUID, Long> epochs = new HashMap<>();
    private final Map<UUID, Person> people = new HashMap<>();
    private final LinkedBlockingQueue<Delivery> deliveries = new LinkedBlockingQueue<>();
    private volatile Runnable beforeSend = () -> {};
    private final VoicechatServerApi api = proxy(VoicechatServerApi.class, (instance, method, args) -> switch (method.getName()) {
        case "getConnectionOf" -> people.get(args[0]).voice();
        case "createPacket" -> nativeObject(ConvertablePacket.class, "plugins.impl.packets.ConvertablePacketImpl", new Class<?>[0]);
        case "getServerConfig" -> proxy(ConfigAccessor.class, (config, accessor, parameters) -> parameters[1]);
        case "createPosition" -> nativeObject(Position.class, "plugins.impl.PositionImpl",
            new Class<?>[]{double.class, double.class, double.class}, args);
        case "sendStaticSoundPacketTo", "sendLocationalSoundPacketTo" -> {
            var receiver = (VoicechatConnection) args[0];
            var packet = (SoundPacket) args[1];
            beforeSend.run();
            var nativePacket = packet.getClass().getMethod("getPacket").invoke(packet);
            var callbackPacket = packet.getClass().getConstructor(nativePacket.getClass()).newInstance(nativePacket);
            var voice = (VoicechatServerApi) instance;
            boolean forgedPacketCancelled = !(packet instanceof StaticSoundPacket) || cancelled(voice, receiver,
                packet.staticSoundPacketBuilder().opusEncodedData(packet.getOpusEncodedData().clone()).build());
            deliveries.add(new Delivery(receiver, packet, cancelled(voice, receiver, (SoundPacket) callbackPacket), forgedPacketCancelled));
            yield null;
        }
        default -> throw new AssertionError(method.getName());
    });

    @AfterEach
    void close() {
        directory.close();
    }

    @Test
    void liveCaptureUsesSeparateAnonymousStreamsAndDeliversOncePerListener() throws Exception {
        var first = person(Role.PARTICIPANT);
        var second = person(Role.PARTICIPANT);
        var listener = person(Role.PARTICIPANT);
        var denied = person(Role.PARTICIPANT);
        var bothSpeakers = Set.of(first.id(), second.id());
        var firstOnly = Set.of(first.id());
        var weakerBug = Route.radio(2, 897, bothSpeakers, bothSpeakers, Map.of(listener.id(), 40));
        var clearerBug = Route.radio(2, 898, firstOnly, firstOnly, Map.of(listener.id(), 80));
        var weakerDevice = new UUID(0, 1);
        publish(Map.of(weakerDevice, weakerBug, new UUID(0, 2), clearerBug));

        microphone(first, 10, false);
        microphone(second, 20, false);

        var a = next();
        var b = next();
        assertFalse(a.cancelled());
        assertFalse(b.cancelled());
        assertTrue(a.forgedPacketCancelled());
        assertTrue(b.forgedPacketCancelled());
        assertSame(listener.voice(), a.listener());
        assertSame(listener.voice(), b.listener());
        assertNotEquals(a.packet().getChannelId(), b.packet().getChannelId());
        assertNotEquals(first.id(), a.packet().getSender());
        assertNotEquals(second.id(), b.packet().getSender());
        assertEquals(80, RadioVoiceMetadata.clarity(a.packet().getChannelId(), a.packet().getSender()));
        assertEquals(40, RadioVoiceMetadata.clarity(b.packet().getChannelId(), b.packet().getSender()));
        assertEquals(10, a.packet().getSequenceNumber());
        assertEquals(20, b.packet().getSequenceNumber());
        assertTrue(cancelled(api, listener.voice(), a.packet()));
        assertTrue(cancelled(api, denied.voice(), a.packet()));

        publish(Map.of(weakerDevice, weakerBug));
        microphone(first, 30, false);
        var fallback = next();
        assertFalse(fallback.cancelled());
        assertEquals(30, fallback.packet().getSequenceNumber());
        assertEquals(a.packet().getChannelId(), fallback.packet().getChannelId());
        assertEquals(40, RadioVoiceMetadata.clarity(fallback.packet().getChannelId(), fallback.packet().getSender()));
    }

    @Test
    void removalAndReselectionRevokeAnAlreadyQueuedPacket() throws Exception {
        var speaker = person(Role.PARTICIPANT);
        var listener = person(Role.PARTICIPANT);
        var device = UUID.randomUUID();
        var route = clearRadio(1, Set.of(speaker.id()), listener.id());
        publish(Map.of(device, route));

        beforeSend = () -> {
            DeviceVoiceRouting.revoke(server, device);
            publish(Map.of(device, route));
            beforeSend = () -> {};
        };
        microphone(speaker, 10, false);
        assertTrue(next().cancelled());

        microphone(speaker, 11, false);
        var original = next();
        assertFalse(original.cancelled());

        var retuned = Route.radio(1, 897, Set.of(speaker.id()), Set.of(speaker.id()), Map.of(listener.id(), 55));
        beforeSend = () -> {
            DeviceVoiceRouting.revokeRadioListener(server, listener.id());
            publish(Map.of(device, retuned));
            beforeSend = () -> {};
        };
        microphone(speaker, 12, false);
        assertTrue(next().cancelled());

        microphone(speaker, 13, false);
        var current = next();
        assertFalse(current.cancelled());
        assertEquals(original.packet().getChannelId(), current.packet().getChannelId());
        assertEquals(55, RadioVoiceMetadata.clarity(current.packet().getChannelId(), current.packet().getSender()));
    }

    @Test
    void captureAndPlaybackHaveIndependentPermissions() throws Exception {
        var speaker = person(Role.PARTICIPANT);
        var listener = person(Role.PARTICIPANT);
        var observer = person(Role.OBSERVER);
        var recorder = new UUID(0, 1);
        var radio = new UUID(0, 2);
        var playback = new UUID(0, 3);
        var buffer = new CaptureBuffer();
        var point = new Vec3(3, 4, 5);
        publish(Map.of(
            recorder, Route.recording(1, Set.of(speaker.id(), observer.id()), Set.of(), buffer),
            radio, Route.radio(1, 897, Set.of(speaker.id(), observer.id()), Set.of(), Map.of(listener.id(), 100)),
            playback, Route.playback(2, speaker.id(), Set.of(listener.id()), point, 8)));

        microphone(observer, 10, false);
        microphone(speaker, 20, true);
        microphone(speaker, 30, false);
        var live = next();
        assertFalse(live.cancelled());
        assertEquals(30, live.packet().getSequenceNumber());
        var captured = buffer.poll();
        assertNotNull(captured);
        assertEquals(speaker.id(), captured.speaker());
        assertEquals(30, captured.sequence());

        assertFalse(DeviceVoiceRouting.playback(server, UUID.randomUUID(), playback, 2, 0, new byte[]{42}));
        assertFalse(DeviceVoiceRouting.playback(server, match, playback, 1, 0, new byte[]{42}));
        assertTrue(DeviceVoiceRouting.playback(server, match, playback, 2, 0, new byte[]{42}));
        var played = next();
        assertFalse(played.cancelled());
        var location = assertInstanceOf(LocationalSoundPacket.class, played.packet());
        assertEquals(point.x, location.getPosition().getX());
        assertEquals(8, location.getDistance());
        assertNull(buffer.poll());
    }

    @Test
    void muteAndReconnectionInvalidateTheProjectionBeforeForwarding() throws Exception {
        var speaker = person(Role.PARTICIPANT);
        var listener = person(Role.PARTICIPANT);
        var radio = UUID.randomUUID();
        var route = clearRadio(3, Set.of(speaker.id()), listener.id());
        publish(Map.of(radio, route));

        beforeSend = () -> directory.mute(Set.of(speaker.id()));
        microphone(speaker, 10, false);
        assertTrue(next().cancelled());

        directory.mute(Set.of());
        publish(Map.of(radio, route));
        beforeSend = () -> directory.attach(new Object(), listener.id(), context, Status.ACTIVE, Role.PARTICIPANT);
        microphone(speaker, 11, false);
        assertTrue(next().cancelled());
    }

    @Test
    void aVoiceOnlyReconnectRevokesQueuedAudioAndUsesANewPlaybackStream() throws Exception {
        var device = UUID.randomUUID();
        var speaker = person(Role.PARTICIPANT);
        var listener = person(Role.PARTICIPANT);
        var routes = Map.of(device, clearRadio(3, Set.of(speaker.id()), listener.id()));
        publish(routes);

        microphone(speaker, 10, false);
        var first = next();
        assertFalse(first.cancelled());

        beforeSend = () -> {
            deliver(PlayerDisconnectedEvent.class, proxy(PlayerDisconnectedEvent.class, (instance, method, args) -> switch (method.getName()) {
                case "getVoicechat" -> api;
                case "getPlayerUuid" -> speaker.id();
                default -> throw new AssertionError(method.getName());
            }));
            beforeSend = () -> {};
        };
        microphone(speaker, 11, false);
        assertTrue(next().cancelled());

        deliver(PlayerConnectedEvent.class, proxy(PlayerConnectedEvent.class, (instance, method, args) -> switch (method.getName()) {
            case "getVoicechat" -> api;
            case "getConnection" -> speaker.voice();
            default -> throw new AssertionError(method.getName());
        }));
        publish(routes);
        microphone(speaker, 0, false);
        var reconnected = next();
        assertFalse(reconnected.cancelled());
        assertNotEquals(first.packet().getChannelId(), reconnected.packet().getChannelId());
        assertEquals(0, reconnected.packet().getSequenceNumber());
    }

    @Test
    void directVoiceTakesPrecedenceWhenTheListenerCanHearIt() throws Exception {
        var radio = UUID.randomUUID();
        var playback = UUID.randomUUID();
        var speaker = person(Role.PARTICIPANT);
        var listener = person(Role.PARTICIPANT);
        var positions = Map.of(speaker.id(), Vec3.ZERO, listener.id(), new Vec3(32, 0, 0));
        var routes = Map.of(
            radio, clearRadio(1, Set.of(speaker.id()), listener.id()),
            playback, Route.playback(2, speaker.id(), Set.of(listener.id()), Vec3.ZERO, 8));
        publish(routes, Map.of(speaker.id(), Set.of(listener.id())), positions);
        microphone(speaker, 10, false);
        microphone(speaker, 11, true);
        assertTrue(DeviceVoiceRouting.playback(server, match, playback, 2, 0, new byte[]{42}));
        var whisper = next();
        assertFalse(whisper.cancelled());
        assertInstanceOf(StaticSoundPacket.class, whisper.packet());
        assertEquals(11, whisper.packet().getSequenceNumber());
        assertInstanceOf(LocationalSoundPacket.class, next().packet());
    }

    @Test
    void measuresVoiceQueueAtThePlacedBugLimit() throws Exception {
        var players = new ArrayList<Person>();
        for (int index = 0; index < 16; index++) players.add(person(Role.PARTICIPANT));
        var speakers = Set.copyOf(people.keySet());
        var routes = new HashMap<UUID, Route>();
        for (var player : players) {
            routes.put(UUID.randomUUID(), clearRadio(1, speakers, player.id()));
        }
        publish(routes);
        for (int sequence = 0; sequence < 10; sequence++) {
            publish(routes);
            for (var player : players) microphone(player, sequence, false);
            for (int delivery = 0; delivery < players.size() * (players.size() - 1); delivery++) assertFalse(next().cancelled());
        }

        long publishedNanos = 0;
        long started = System.nanoTime();
        var before = DeviceVoiceRouting.metrics(server);
        for (int sequence = 10; sequence < 60; sequence++) {
            long nextPacketAt = started + TimeUnit.MILLISECONDS.toNanos(20L * (sequence - 10));
            long delay = nextPacketAt - System.nanoTime();
            while (delay > 0) {
                LockSupport.parkNanos(delay);
                delay = nextPacketAt - System.nanoTime();
            }
            if (sequence % 5 == 0) {
                long publishAt = System.nanoTime();
                publish(routes);
                publishedNanos += System.nanoTime() - publishAt;
            }
            for (var player : players) microphone(player, sequence, false, new byte[80]);
        }

        int expected = 50 * players.size() * (players.size() - 1);
        for (int delivery = 0; delivery < expected; delivery++) assertFalse(next().cancelled());
        var metrics = DeviceVoiceRouting.metrics(server);
        assertEquals(expected, metrics.authorizedDeliveries() - before.authorizedDeliveries());
        assertEquals(0, metrics.queueDrops() - before.queueDrops());
        assertEquals(expected * 80, metrics.opusBytes() - before.opusBytes());
        System.out.printf("Device voice load: %d speakers, %d receivers, %d routes, %d authorized packets, %d Opus bytes,"
                + " queue high-water %d/256 jobs, %d drops, mean publish %.3f ms%n",
            players.size(), players.size(), routes.size(), expected, metrics.opusBytes() - before.opusBytes(),
            metrics.queueHighWater(), metrics.queueDrops() - before.queueDrops(), publishedNanos / 10_000_000.0);
    }

    private static Route clearRadio(long revision, Set<UUID> speakers, UUID listener) {
        return Route.radio(revision, 897, speakers, speakers, Map.of(listener, 100));
    }

    private void publish(Map<UUID, Route> routes) {
        publish(routes, Map.of(), Map.of());
    }

    private void publish(Map<UUID, Route> routes, Map<UUID, Set<UUID>> audible, Map<UUID, Vec3> positions) {
        contribution.sink().replace(new AcousticVoiceSnapshot(Set.copyOf(people.keySet()), audible), epochs);
        DeviceVoiceRouting.publish(server, new Snapshot(match, context, epochs, routes, positions), api);
    }

    private Person person(Role role) {
        UUID id = UUID.randomUUID();
        Object binding = new Object();
        var player = proxy(ServerPlayer.class, (instance, method, args) -> switch (method.getName()) {
            case "getUuid" -> id;
            case "getPlayer" -> binding;
            default -> throw new AssertionError(method.getName());
        });
        var voice = proxy(VoicechatConnection.class, (instance, method, args) -> switch (method.getName()) {
            case "getPlayer" -> player;
            case "isConnected", "isInstalled" -> true;
            case "isDisabled", "isInGroup" -> false;
            case "getGroup" -> null;
            default -> throw new AssertionError(method.getName());
        });
        var person = new Person(id, binding, voice);
        people.put(id, person);
        epochs.put(id, directory.attach(binding, id, context, Status.ACTIVE, role));
        return person;
    }

    private void microphone(Person speaker, long sequence, boolean whisper) throws Exception {
        microphone(speaker, sequence, whisper, new byte[]{1, 2, 3});
    }

    private void microphone(Person speaker, long sequence, boolean whisper, byte[] opus) throws Exception {
        var mic = nativeObject(Object.class, "voice.common.MicPacket",
            new Class<?>[]{byte[].class, boolean.class, long.class}, opus, whisper, sequence);
        var packet = nativeObject(MicrophonePacket.class, "plugins.impl.packets.MicrophonePacketImpl",
            new Class<?>[]{mic.getClass(), UUID.class}, mic, speaker.id());
        var event = proxy(MicrophonePacketEvent.class, (instance, method, args) -> switch (method.getName()) {
            case "getVoicechat" -> api;
            case "getSenderConnection" -> speaker.voice();
            case "getPacket" -> packet;
            case "cancel" -> true;
            default -> throw new AssertionError(method.getName());
        });
        deliver(MicrophonePacketEvent.class, event);
    }

    private Delivery next() throws InterruptedException {
        var delivery = deliveries.poll(3, TimeUnit.SECONDS);
        assertNotNull(delivery);
        return delivery;
    }

    private static boolean cancelled(VoicechatServerApi api, VoicechatConnection listener, SoundPacket packet) {
        return packet instanceof StaticSoundPacket
            ? cancelled(api, listener, packet, StaticSoundPacketEvent.class)
            : cancelled(api, listener, packet, LocationalSoundPacketEvent.class);
    }

    private static <T extends SoundPacketEvent<?>> boolean cancelled(VoicechatServerApi api, VoicechatConnection listener,
            SoundPacket packet, Class<T> type) {
        boolean[] denied = {false};
        var event = proxy(type, (instance, method, args) -> switch (method.getName()) {
            case "getVoicechat" -> api;
            case "getSenderConnection" -> null;
            case "getReceiverConnection" -> listener;
            case "getSource" -> SoundPacketEvent.SOURCE_PLUGIN;
            case "getPacket" -> packet;
            case "cancel" -> { denied[0] = true; yield true; }
            default -> throw new AssertionError(method.getName());
        });
        deliver(type, event);
        return denied[0];
    }

    private static Map<Class<?>, Consumer<?>> registeredHandlers() {
        Map<Class<?>, Consumer<?>> handlers = new HashMap<>();
        new VeiledVoicechatPlugin().registerEvents(new EventRegistration() {
            @Override
            public <T extends Event> void registerEvent(Class<T> type, Consumer<T> handler, int priority) {
                handlers.put(type, handler);
            }
        });
        return Map.copyOf(handlers);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Event> void deliver(Class<T> type, T event) {
        ((Consumer<T>) HANDLERS.get(type)).accept(event);
    }

    private static <T> T nativeObject(Class<T> type, String name, Class<?>[] signature, Object... args)
            throws ReflectiveOperationException {
        return type.cast(Class.forName("de.maxhenkel.voicechat." + name).getConstructor(signature).newInstance(args));
    }
}
