package net.methanium.veiled.infrastructure.voice;

import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.packets.LocationalSoundPacket;
import de.maxhenkel.voicechat.api.packets.SoundPacket;
import de.maxhenkel.voicechat.api.packets.StaticSoundPacket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.voice.DeviceVoiceRouting.Metrics;
import net.methanium.veiled.infrastructure.voice.DeviceVoiceRouting.MicrophoneFrame;
import net.methanium.veiled.infrastructure.voice.DeviceVoiceRouting.Route;
import net.methanium.veiled.infrastructure.voice.DeviceVoiceRouting.Snapshot;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Endpoint;
import net.methanium.veiled.spatial.SpatialContextId;

final class DeviceVoiceTransport implements AutoCloseable {
    private static final int MAX_OPUS_BYTES = 1275;
    private static final long MAX_FRAME_AGE = TimeUnit.MILLISECONDS.toNanos(150);
    private static final long MAX_PROJECTION_AGE = TimeUnit.MILLISECONDS.toNanos(250);
    private static final ThreadLocal<Emission> SENDING = new ThreadLocal<>();

    private record VoiceConnection(UUID minecraftConnection, UUID generation, boolean connected) {}
    private static final VoiceConnection UNOBSERVED = new VoiceConnection(null, null, true);

    private record VoiceScope(VoicechatServerApi api, SpatialContextId context) {}
    private record Listener(VoicechatConnection connection, Object binding, VoiceConnection voice) {}
    private record BoundRoute(UUID id, Route route, Object lease, Map<UUID, Object> listenerLeases) {}
    private record Published(Snapshot snapshot, VoicechatServerApi api, long at, Map<UUID, Listener> listeners,
            Map<UUID, BoundRoute> routes, Map<UUID, List<BoundRoute>> captures, double whisperDistance) {
        boolean fresh(long now) {
            return now - at >= 0 && now - at < MAX_PROJECTION_AGE;
        }
    }

    private record Capture(UUID match, Object binding, Endpoint speaker, VoiceConnection voice, boolean whispering,
            MicrophoneFrame frame, List<BoundRoute> routes) {}
    private record RadioDelivery(BoundRoute route, int clarity) {}
    private record Playback(UUID match, BoundRoute route, Endpoint operator, long sequence, byte[] opus, long at) {}

    private final UUID server;
    private final UUID streamSalt = UUID.randomUUID();
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(256), Thread.ofPlatform().daemon().name("Veiled-Device-Voice-", 0).factory());
    private final AtomicInteger queueHighWater = new AtomicInteger();
    private final LongAdder queueDrops = new LongAdder();
    private final LongAdder authorizedDeliveries = new LongAdder();
    private final LongAdder opusBytes = new LongAdder();
    private final LongAdder capturedFrames = new LongAdder();
    private final LongAdder captureDrops = new LongAdder();
    private final Map<UUID, VoiceConnection> voiceConnections = new ConcurrentHashMap<>();
    private volatile VoiceScope voiceScope;
    private volatile Published published;
    private boolean loggedFailure;

    DeviceVoiceTransport(UUID server) {
        this.server = server;
    }

    void publish(Snapshot snapshot, VoicechatServerApi api) {
        if (api != null) voiceScope = new VoiceScope(api, snapshot.context());

        var spatial = VeiledVoiceRouting.servers().get(server);
        Map<UUID, Listener> listeners = new HashMap<>();
        if (api != null && spatial != null) {
            var ids = new HashSet<UUID>();
            for (var route : snapshot.routes().values()) ids.addAll(route.listeners());
            for (UUID id : ids) {
                var connection = api.getConnectionOf(id);
                if (connection == null || !connection.isConnected() || connection.isDisabled() || connection.isInGroup()) continue;
                var binding = connection.getPlayer().getPlayer();
                var member = spatial.endpoint(binding);
                if (member == null || !id.equals(member.playerId())) continue;
                var voice = voiceConnection(member);
                if (voice.connected()) listeners.put(id, new Listener(connection, binding, voice));
            }
        }

        Map<UUID, BoundRoute> routes = new HashMap<>();
        var previous = published;
        boolean sameContext = previous != null && previous.api() == api && previous.snapshot().matchId().equals(snapshot.matchId())
            && previous.snapshot().context().equals(snapshot.context());
        snapshot.routes().forEach((id, route) -> {
            var old = sameContext ? previous.routes().get(id) : null;
            boolean sameRoute = sameRoute(old, route);
            Map<UUID, Object> leases = new HashMap<>();
            for (var listener : route.listeners()) {
                var before = old == null ? null : old.listenerLeases().get(listener);
                boolean current = before != null && sameRoute && sameListener(previous, listeners, listener, snapshot);
                leases.put(listener, current ? before : new Object());
            }
            routes.put(id, new BoundRoute(id, route, sameRoute ? old.lease() : new Object(), Map.copyOf(leases)));
        });

        double whisperDistance = snapshot.positions().isEmpty() ? 0 : DeviceVoiceRouting.whisperDistance(api);
        published = bind(snapshot, api, System.nanoTime(), Map.copyOf(listeners), Map.copyOf(routes), whisperDistance);
    }

    private static boolean sameRoute(BoundRoute before, Route now) {
        if (before == null) return false;
        var old = before.route();
        if (old.revision() != now.revision() || old.recording() != now.recording()) return false;
        if (old.radio() != null || now.radio() != null)
            return old.radio() != null && now.radio() != null && old.radio().frequency() == now.radio().frequency();
        if (old.playback() == null || now.playback() == null) return old.playback() == now.playback();
        return old.playback().operator().equals(now.playback().operator());
    }

    private static boolean sameListener(Published previous, Map<UUID, Listener> listeners, UUID id, Snapshot snapshot) {
        var before = previous.listeners().get(id);
        var now = listeners.get(id);
        return before != null && now != null && before.binding() == now.binding() && before.voice() == now.voice()
            && java.util.Objects.equals(previous.snapshot().memberEpochs().get(id), snapshot.memberEpochs().get(id));
    }

    private static Published bind(Snapshot snapshot, VoicechatServerApi api, long at, Map<UUID, Listener> listeners,
            Map<UUID, BoundRoute> routes, double whisperDistance) {
        Map<UUID, List<BoundRoute>> captures = new HashMap<>();
        routes.values().stream().sorted(Comparator.comparing(BoundRoute::id)).forEach(route -> {
            if (route.route().listeners().isEmpty() && route.route().recording() == null) return;
            for (var speaker : route.route().speakers()) captures.computeIfAbsent(speaker, ignored -> new ArrayList<>()).add(route);
        });
        captures.replaceAll((speaker, candidates) -> List.copyOf(candidates));
        return new Published(snapshot, api, at, listeners, routes, Map.copyOf(captures), whisperDistance);
    }

    void voiceConnectionChanged(VoicechatServerApi api, Endpoint member, boolean connected) {
        var scope = voiceScope;
        if (scope == null || scope.api() != api) return;
        boolean inContext = scope.context().equals(member.contextId()) && member.role() == SpatialVoiceSnapshot.Role.PARTICIPANT;
        if (inContext || voiceConnection(member) != UNOBSERVED) {
            voiceConnections.put(member.playerId(),
                new VoiceConnection(member.connectionId(), connected ? UUID.randomUUID() : null, connected));
        }
    }

    private VoiceConnection voiceConnection(Endpoint member) {
        var voice = voiceConnections.get(member.playerId());
        return voice != null && member.connectionId().equals(voice.minecraftConnection()) ? voice : UNOBSERVED;
    }

    void invalidate() {
        published = null;
    }

    void revoke(UUID device) {
        var previous = published;
        if (previous == null || !previous.routes().containsKey(device)) return;
        var routes = new HashMap<>(previous.routes());
        routes.remove(device);
        replaceRoutes(previous, routes);
    }

    void revokeRadioListener(UUID listener) {
        var previous = published;
        if (previous == null) return;

        Map<UUID, BoundRoute> routes = new HashMap<>(previous.routes());
        boolean changed = false;
        for (var entry : routes.entrySet()) {
            var bound = entry.getValue();
            var route = bound.route();
            var radio = route.radio();
            if (radio == null || !radio.listenerClarity().containsKey(listener)) continue;

            var clarity = new HashMap<>(radio.listenerClarity());
            clarity.remove(listener);
            var leases = new HashMap<>(bound.listenerLeases());
            leases.remove(listener);
            var replacement = Route.radio(route.revision(), radio.frequency(), route.speakers(), route.whisperSpeakers(), clarity);
            entry.setValue(new BoundRoute(bound.id(), replacement, bound.lease(), Map.copyOf(leases)));
            changed = true;
        }
        if (changed) replaceRoutes(previous, routes);
    }

    private void replaceRoutes(Published previous, Map<UUID, BoundRoute> routes) {
        var descriptors = new HashMap<UUID, Route>();
        routes.forEach((id, bound) -> descriptors.put(id, bound.route()));
        var snapshot = previous.snapshot();
        var next = new Snapshot(snapshot.matchId(), snapshot.context(), snapshot.memberEpochs(), descriptors, snapshot.positions());
        published = bind(next, previous.api(), previous.at(), previous.listeners(), Map.copyOf(routes), previous.whisperDistance());
    }

    void microphone(MicrophonePacketEvent event, Object player, SpatialVoiceSnapshot spatial, Endpoint speaker) {
        var projection = published;
        long now = System.nanoTime();
        if (projection == null || projection.api() == null || !projection.fresh(now)
                || !DeviceVoicePolicy.mayCapture(spatial, projection.snapshot(), speaker)) return;
        List<BoundRoute> routes = projection.captures().get(speaker.playerId());
        if (routes == null || projection.api() != event.getVoicechat()) return;
        var sender = event.getSenderConnection();
        var voice = voiceConnection(speaker);
        if (!voice.connected() || sender == null || !sender.isConnected() || !sender.isInstalled() || sender.isInGroup()) return;

        var packet = event.getPacket();
        byte[] bytes = packet.getOpusEncodedData();
        if (bytes == null || bytes.length > MAX_OPUS_BYTES) return;
        long sequence = packet.staticSoundPacketBuilder().build().getSequenceNumber();
        if (sequence < 0) return;
        UUID generation = voice.generation() == null ? speaker.connectionId() : voice.generation();
        var frame = new MicrophoneFrame(speaker.playerId(), generation, now, sequence, bytes);
        var capture = new Capture(projection.snapshot().matchId(), player, speaker, voice, packet.isWhispering(), frame, routes);
        submit(() -> process(capture));
    }

    boolean playback(UUID match, UUID device, long revision, long sequence, byte[] opus) {
        var projection = published;
        long now = System.nanoTime();
        if (projection == null || projection.api() == null || !projection.fresh(now) || !projection.snapshot().matchId().equals(match)
                || opus == null || opus.length > MAX_OPUS_BYTES || sequence < 0) return false;
        var route = projection.routes().get(device);
        if (route == null || route.route().revision() != revision || route.route().playback() == null) return false;

        var spatial = VeiledVoiceRouting.servers().get(server);
        var operator = DeviceVoicePolicy.member(spatial, route.route().playback().operator());
        if (!DeviceVoicePolicy.mayCapture(spatial, projection.snapshot(), operator)) return false;

        var playback = new Playback(match, route, operator, sequence, opus.clone(), now);
        return submit(() -> process(playback));
    }

    private boolean submit(Runnable task) {
        try {
            worker.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException failure) {
                    if (!loggedFailure) {
                        loggedFailure = true;
                        Veiled.LOGGER.warn("Device audio processing failed", failure);
                    }
                }
            });
            queueHighWater.accumulateAndGet(worker.getQueue().size(), Math::max);
            return true;
        } catch (RejectedExecutionException full) {
            queueDrops.increment();
            return false;
        }
    }

    private void process(Capture capture) {
        var projection = current(capture.match(), capture.frame().receivedAtNanos());
        if (projection == null) return;
        var spatial = VeiledVoiceRouting.servers().get(server);
        var speaker = spatial == null ? null : spatial.endpoint(capture.binding());
        if (!DeviceVoicePolicy.mayCapture(spatial, projection.snapshot(), speaker)
                || !sameCaptureSpeaker(capture, speaker)) return;

        var deliveries = new HashMap<UUID, RadioDelivery>();
        for (var requested : capture.routes()) {
            var bound = currentRoute(projection, requested);
            if (bound == null || !accepts(bound, speaker.playerId(), capture.whispering())
                    || !accepts(requested, speaker.playerId(), capture.whispering())) continue;
            var recorder = bound.route().recording();
            if (recorder != null) {
                if (recorder == requested.route().recording() && capture.frame().opusLength() != 0
                        && captureStillAllowed(capture, requested)) {
                    if (recorder.offer(capture.frame())) capturedFrames.increment();
                    else captureDrops.increment();
                }
                continue;
            }

            var radio = bound.route().radio();
            if (radio == null) continue;

            for (UUID recipient : requested.listenerLeases().keySet()) {
                if (recipient.equals(speaker.playerId())) continue;

                int clarity = radio.listenerClarity().getOrDefault(recipient, 0);
                var best = deliveries.get(recipient);
                if (clarity == 0 || best != null && clarity <= best.clarity()) continue;

                var target = projection.listeners().get(recipient);
                if (target == null || !currentListener(bound, requested, recipient)) continue;
                var listener = spatial.endpoint(target.binding());
                if (!DeviceVoicePolicy.eligible(spatial, projection.snapshot(), listener)
                        || hasDirectVoice(spatial, projection, capture, target.binding(), speaker, listener)) continue;

                deliveries.put(recipient, new RadioDelivery(requested, clarity));
            }
        }
        if (deliveries.isEmpty()) return;

        var stream = radioStreamId(capture.match(), capture.frame().connectionId());
        var opus = capture.frame().opus();
        var packets = new HashMap<Integer, StaticSoundPacket>();
        deliveries.forEach((recipient, delivery) -> {
            var target = projection.listeners().get(recipient);
            var packet = packets.computeIfAbsent(delivery.clarity(), clarity -> projection.api().createPacket().staticSoundPacketBuilder()
                .channelId(stream).sender(RadioVoiceMetadata.sender(stream, clarity))
                .sequenceNumber(capture.frame().sequence()).opusEncodedData(opus).build());
            var emission = new Emission(this, projection.api(), packet, recipient, target,
                capture.match(), delivery.route(), capture, null, capture.frame().receivedAtNanos());
            send(emission, target);
        });
    }

    private boolean captureStillAllowed(Capture capture, BoundRoute requested) {
        var projection = current(capture.match(), capture.frame().receivedAtNanos());
        if (projection == null) return false;
        var bound = currentRoute(projection, requested);
        if (bound == null || bound.route().recording() != requested.route().recording()) return false;
        var frame = VeiledVoiceRouting.servers().get(server);
        var member = frame == null ? null : frame.endpoint(capture.binding());
        return DeviceVoicePolicy.mayCapture(frame, projection.snapshot(), member)
            && sameCaptureSpeaker(capture, member) && accepts(bound, member.playerId(), capture.whispering());
    }

    private void process(Playback playback) {
        var projection = current(playback.match(), playback.at());
        if (projection == null) return;
        var bound = currentRoute(projection, playback.route());
        if (bound == null || bound.route().playback() == null || !validOperator(projection, playback.operator())) return;

        var emitter = bound.route().playback();
        var position = emitter.position();
        var stream = streamId(playback.match(), bound, emitter.operator());
        var packet = projection.api().createPacket().locationalSoundPacketBuilder().channelId(stream).sender(stream)
            .position(projection.api().createPosition(position.x, position.y, position.z)).distance(emitter.distance())
            .sequenceNumber(playback.sequence()).opusEncodedData(playback.opus()).build();
        for (UUID recipient : playback.route().listenerLeases().keySet()) {
            var target = projection.listeners().get(recipient);
            if (target == null || !currentListener(bound, playback.route(), recipient)) continue;
            send(new Emission(this, projection.api(), packet, recipient, target, playback.match(), playback.route(),
                null, playback.operator(), playback.at()), target);
        }
    }

    private boolean validOperator(Published projection, Endpoint expected) {
        var spatial = VeiledVoiceRouting.servers().get(server);
        var owner = DeviceVoicePolicy.member(spatial, expected.playerId());
        return expected.equals(owner) && DeviceVoicePolicy.mayCapture(spatial, projection.snapshot(), owner);
    }

    private boolean sameCaptureSpeaker(Capture capture, Endpoint speaker) {
        return capture.speaker().equals(speaker) && capture.voice() == voiceConnection(speaker);
    }

    private Published current(UUID match, long frameAt) {
        long now = System.nanoTime();
        var projection = published;
        return projection != null && projection.api() != null && projection.snapshot().matchId().equals(match)
            && now - frameAt >= 0 && now - frameAt < MAX_FRAME_AGE && projection.fresh(now) ? projection : null;
    }

    private static BoundRoute currentRoute(Published projection, BoundRoute requested) {
        var bound = projection.routes().get(requested.id());
        return bound != null && bound.lease() == requested.lease() ? bound : null;
    }

    private static boolean accepts(BoundRoute route, UUID speaker, boolean whispering) {
        return (whispering ? route.route().whisperSpeakers() : route.route().speakers()).contains(speaker);
    }

    private static boolean currentListener(BoundRoute current, BoundRoute before, UUID id) {
        Object lease = current.listenerLeases().get(id);
        return lease != null && lease == before.listenerLeases().get(id);
    }

    private UUID radioStreamId(UUID match, UUID source) {
        // The microphone sequence stays continuous when another bug becomes the clearest source.
        ByteBuffer identity = ByteBuffer.allocate(48);
        for (UUID part : List.of(streamSalt, match, source)) {
            identity.putLong(part.getMostSignificantBits()).putLong(part.getLeastSignificantBits());
        }
        return UUID.nameUUIDFromBytes(identity.array());
    }

    private UUID streamId(UUID match, BoundRoute route, UUID source) {
        ByteBuffer identity = ByteBuffer.allocate(72);
        for (UUID part : List.of(streamSalt, match, route.id(), source)) {
            identity.putLong(part.getMostSignificantBits()).putLong(part.getLeastSignificantBits());
        }
        identity.putLong(route.route().revision());
        return UUID.nameUUIDFromBytes(identity.array());
    }

    private static final class Emission {
        final DeviceVoiceTransport owner;
        final VoicechatServerApi api;
        final SoundPacket packet;
        final UUID recipient;
        final Listener target;
        final UUID match;
        final BoundRoute route;
        final Capture capture;
        final Endpoint operator;
        final long at;
        boolean allowed;

        Emission(DeviceVoiceTransport owner, VoicechatServerApi api, SoundPacket packet, UUID recipient, Listener target,
                UUID match, BoundRoute route, Capture capture, Endpoint operator, long at) {
            this.owner = owner;
            this.api = api;
            this.packet = packet;
            this.recipient = recipient;
            this.target = target;
            this.match = match;
            this.route = route;
            this.capture = capture;
            this.operator = operator;
            this.at = at;
        }
    }

    private static void send(Emission emission, Listener target) {
        // SVC dispatches the outgoing event synchronously within these API calls.
        SENDING.set(emission);
        try {
            switch (emission.packet) {
                case StaticSoundPacket packet -> emission.api.sendStaticSoundPacketTo(target.connection(), packet);
                case LocationalSoundPacket packet -> emission.api.sendLocationalSoundPacketTo(target.connection(), packet);
                default -> throw new IllegalStateException("Unexpected device packet");
            }
        } finally {
            SENDING.remove();
        }
    }

    static boolean sendingDevicePacket() {
        return SENDING.get() != null;
    }

    static boolean allows(SoundPacket packet, Object receiver, VoicechatServerApi api) {
        var emission = SENDING.get();
        if (emission == null || emission.allowed || receiver != emission.target.binding() || api != emission.api
                || !emission.packet.getChannelId().equals(packet.getChannelId())
                || !emission.packet.getSender().equals(packet.getSender())
                || emission.packet.getSequenceNumber() != packet.getSequenceNumber()
                || emission.packet.getOpusEncodedData() != packet.getOpusEncodedData()
                || !emission.owner.authorize(emission)) return false;

        emission.allowed = true;
        emission.owner.authorizedDeliveries.increment();
        emission.owner.opusBytes.add(packet.getOpusEncodedData().length);
        return true;
    }

    private boolean authorize(Emission emission) {
        var projection = current(emission.match, emission.at);
        if (projection == null || projection.api() != emission.api) return false;
        var bound = currentRoute(projection, emission.route);
        if (bound == null || !currentListener(bound, emission.route, emission.recipient)) return false;
        var frame = VeiledVoiceRouting.servers().get(server);
        var listener = frame == null ? null : frame.endpoint(emission.target.binding());
        if (!DeviceVoicePolicy.eligible(frame, projection.snapshot(), listener)
                || emission.target.voice() != voiceConnection(listener)) return false;

        var capture = emission.capture;
        if (capture == null) {
            if (bound.route().playback() == null || !validOperator(projection, emission.operator)) return false;
            var packet = (LocationalSoundPacket) emission.packet;
            var emitter = bound.route().playback();
            var position = packet.getPosition();
            return position.getX() == emitter.position().x && position.getY() == emitter.position().y
                && position.getZ() == emitter.position().z && packet.getDistance() == emitter.distance();
        }
        var radio = bound.route().radio();
        if (radio == null || radio.listenerClarity().getOrDefault(emission.recipient, 0)
                != RadioVoiceMetadata.clarity(emission.packet.getChannelId(), emission.packet.getSender())) return false;

        var speaker = frame.endpoint(capture.binding());
        return DeviceVoicePolicy.mayCapture(frame, projection.snapshot(), speaker)
            && sameCaptureSpeaker(capture, speaker) && accepts(bound, speaker.playerId(), capture.whispering())
            && !hasDirectVoice(frame, projection, capture, emission.target.binding(), speaker, listener);
    }

    private static boolean hasDirectVoice(SpatialVoiceSnapshot frame, Published projection, Capture capture, Object listenerBinding,
            Endpoint speaker, Endpoint listener) {
        if (frame.proximity(capture.binding(), listenerBinding) != SpatialVoiceSnapshot.Decision.ALLOW) return false;
        if (!capture.whispering()) return true;

        var positions = projection.snapshot().positions();
        var from = positions.get(speaker.playerId());
        var to = positions.get(listener.playerId());
        double range = Math.min(projection.whisperDistance(), frame.candidateDistance(speaker));
        return from != null && to != null && range > 0 && from.distanceToSqr(to) < range * range;
    }

    Metrics metrics() {
        return new Metrics(worker.getQueue().size(), queueHighWater.get(), queueDrops.sum(), authorizedDeliveries.sum(),
            opusBytes.sum(), capturedFrames.sum(), captureDrops.sum());
    }

    @Override
    public void close() {
        published = null;
        voiceScope = null;
        voiceConnections.clear();
        worker.shutdownNow();
    }
}
