package net.methanium.veiled.infrastructure.voice;

import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.packets.SoundPacket;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import net.methanium.veiled.spatial.SpatialContextId;
import net.minecraft.world.phys.Vec3;

public final class DeviceVoiceRouting {
    public record Snapshot(UUID matchId, SpatialContextId context, Map<UUID, Long> memberEpochs, Map<UUID, Route> routes,
            Map<UUID, Vec3> positions) {
        public Snapshot(UUID matchId, SpatialContextId context, Map<UUID, Long> memberEpochs, Map<UUID, Route> routes) {
            this(matchId, context, memberEpochs, routes, Map.of());
        }

        public Snapshot {
            Objects.requireNonNull(matchId);
            Objects.requireNonNull(context);
            memberEpochs = Map.copyOf(memberEpochs);
            routes = Map.copyOf(routes);
            positions = Map.copyOf(positions);
        }

        Snapshot without(UUID device) {
            if (!routes.containsKey(device)) return this;
            var remaining = new java.util.HashMap<>(routes);
            remaining.remove(device);
            return new Snapshot(matchId, context, memberEpochs, remaining, positions);
        }
    }

    public record Route(long revision, int channel, Set<UUID> speakers, Set<UUID> whisperSpeakers, Set<UUID> listeners,
            CaptureBuffer recording, PlaybackEmitter playback) {
        public Route {
            speakers = Set.copyOf(speakers);
            whisperSpeakers = Set.copyOf(whisperSpeakers);
            listeners = Set.copyOf(listeners);
            if (revision < 0 || !speakers.containsAll(whisperSpeakers)) throw new IllegalArgumentException("Invalid capture route");
            if (playback != null) {
                if (channel != 0 || recording != null || !speakers.isEmpty()) throw new IllegalArgumentException("Invalid playback route");
            } else if (recording != null) {
                if (channel != 0 || !listeners.isEmpty()) throw new IllegalArgumentException("Invalid recording route");
            } else if (channel < 1 || channel > 8) {
                throw new IllegalArgumentException("Invalid radio channel");
            }
        }

        public Route(long revision, int channel, Set<UUID> speakers, Set<UUID> listeners) {
            this(revision, channel, speakers, speakers, listeners);
        }

        public Route(long revision, int channel, Set<UUID> speakers, Set<UUID> whisperSpeakers, Set<UUID> listeners) {
            this(revision, channel, speakers, whisperSpeakers, listeners, null, null);
        }

        public static Route recording(long revision, Set<UUID> speakers, CaptureBuffer buffer) {
            return recording(revision, speakers, speakers, buffer);
        }

        public static Route recording(long revision, Set<UUID> speakers, Set<UUID> whisperSpeakers, CaptureBuffer buffer) {
            return new Route(revision, 0, speakers, whisperSpeakers, Set.of(), Objects.requireNonNull(buffer), null);
        }

        public static Route playback(long revision, UUID operator, Set<UUID> listeners, Vec3 position, float distance) {
            return new Route(revision, 0, Set.of(), Set.of(), listeners, null, new PlaybackEmitter(operator, position, distance));
        }
    }

    public record PlaybackEmitter(UUID operator, Vec3 position, float distance) {
        public PlaybackEmitter {
            Objects.requireNonNull(operator);
            Objects.requireNonNull(position);
            if (!Double.isFinite(position.x) || !Double.isFinite(position.y) || !Double.isFinite(position.z)
                    || !Float.isFinite(distance) || distance <= 0) throw new IllegalArgumentException("Invalid playback position or range");
        }
    }

    public record MicrophoneFrame(UUID speaker, UUID connectionId, long receivedAtNanos, long sequence, byte[] opus) {
        public MicrophoneFrame {
            opus = opus.clone();
        }

        @Override
        public byte[] opus() {
            return opus.clone();
        }

        int opusLength() {
            return opus.length;
        }
    }

    public static final class CaptureBuffer {
        private final ArrayBlockingQueue<MicrophoneFrame> pending = new ArrayBlockingQueue<>(256);
        private final LongAdder dropped = new LongAdder();
        private boolean sealed;

        public MicrophoneFrame poll() {
            return pending.poll();
        }

        public long droppedFrames() {
            return dropped.sum();
        }

        public synchronized void seal() {
            sealed = true;
        }

        synchronized boolean offer(MicrophoneFrame frame) {
            if (sealed) return false;
            if (pending.offer(frame)) return true;
            dropped.increment();
            return false;
        }
    }

    public record Metrics(int queued, int queueHighWater, long queueDrops, long authorizedDeliveries, long opusBytes,
            long capturedFrames, long captureDrops) {}

    private static final ConcurrentHashMap<UUID, DeviceVoiceTransport> SERVERS = new ConcurrentHashMap<>();

    private DeviceVoiceRouting() {}

    public static void publish(UUID serverId, Snapshot snapshot) {
        publish(serverId, snapshot, VoiceServerReadiness.deviceApi(VeiledVoiceRouting.servers().get(serverId)));
    }

    static void publish(UUID serverId, Snapshot snapshot, VoicechatServerApi api) {
        if (snapshot.routes().isEmpty() && !SERVERS.containsKey(serverId)) return;
        SERVERS.computeIfAbsent(serverId, DeviceVoiceTransport::new).publish(snapshot, api);
    }

    public static VoicechatApi codecApi(UUID serverId) {
        return VoiceServerReadiness.deviceApi(VeiledVoiceRouting.servers().get(serverId));
    }

    public static double whisperDistance(UUID serverId) {
        return whisperDistance(VoiceServerReadiness.deviceApi(VeiledVoiceRouting.servers().get(serverId)));
    }

    static double whisperDistance(VoicechatServerApi api) {
        return api == null ? 24 : api.getServerConfig().getDouble("whisper_distance", 24);
    }

    public static void invalidate(UUID serverId) {
        var transport = SERVERS.get(serverId);
        if (transport != null) transport.invalidate();
    }

    public static void revoke(UUID serverId, UUID deviceId) {
        var transport = SERVERS.get(serverId);
        if (transport != null) transport.revoke(deviceId);
    }

    public static void clear(UUID serverId) {
        var transport = SERVERS.remove(serverId);
        if (transport != null) transport.close();
    }

    static void clear() {
        SERVERS.keySet().forEach(DeviceVoiceRouting::clear);
    }

    public static Metrics metrics(UUID serverId) {
        var transport = SERVERS.get(serverId);
        return transport == null ? new Metrics(0, 0, 0, 0, 0, 0, 0) : transport.metrics();
    }

    static void voiceConnectionChanged(VoicechatServerApi api, UUID player, boolean connected) {
        for (var frame : VeiledVoiceRouting.servers().values()) {
            var transport = SERVERS.get(frame.serverId());
            if (transport == null) continue;
            var member = DeviceVoicePolicy.member(frame, player);
            if (member != null) transport.voiceConnectionChanged(api, member, connected);
        }
    }

    static void microphone(MicrophonePacketEvent event, Object player, Map<UUID, SpatialVoiceSnapshot> frames) {
        if (SERVERS.isEmpty() || player == null) return;
        for (var frame : frames.values()) {
            var transport = SERVERS.get(frame.serverId());
            if (transport == null) continue;
            var endpoint = frame.endpoint(player);
            if (endpoint != null) {
                transport.microphone(event, player, frame, endpoint);
                return;
            }
        }
    }

    public static boolean playback(UUID serverId, UUID matchId, UUID deviceId, long revision, long sequence, byte[] opus) {
        var transport = SERVERS.get(serverId);
        return transport != null && transport.playback(matchId, deviceId, revision, sequence, opus);
    }

    static boolean sendingDevicePacket() {
        return DeviceVoiceTransport.sendingDevicePacket();
    }

    static boolean allows(SoundPacket packet, Object receiver, VoicechatServerApi api) {
        return DeviceVoiceTransport.allows(packet, receiver, api);
    }
}
