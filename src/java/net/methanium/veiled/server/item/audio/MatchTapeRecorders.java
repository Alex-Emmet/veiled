package net.methanium.veiled.server.item.audio;

import de.maxhenkel.voicechat.api.VoicechatApi;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Function;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticDeviceAudience;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
import net.methanium.veiled.infrastructure.voice.DeviceVoiceRouting;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;

final class MatchTapeRecorders implements AutoCloseable {
    static final int MAX_ACTIVE = 2;
    private static final long PLAYBACK_START_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(2);
    private static final long PLAYBACK_DRAIN_NANOS = TimeUnit.MILLISECONDS.toNanos(150);
    private static final String TEXT = "message.veiled.device.tape_";

    private sealed interface Work permits Capture, Playback {
        void step(long now);
        default void discard() {}
    }

    private record Active(UUID item, ServerPlayer operator, long itemRevision, long routeRevision, Work work) {}
    private record CaptureResult(TapeAudio.Recording recording, boolean failed) {}

    private final class Capture implements Work {
        private final VoicechatApi api;
        private final UUID item;
        private final UUID operator;
        private final long start;
        private final DeviceVoiceRouting.CaptureBuffer buffer = new DeviceVoiceRouting.CaptureBuffer();
        private TapeAudio audio;
        private boolean submitted;
        private volatile long duration = -1;
        private volatile boolean cancelled;
        private volatile CaptureResult result;

        Capture(VoicechatApi api, UUID item, UUID operator, long now) {
            this.api = api;
            this.item = item;
            this.operator = operator;
            start = now;
            audio = new TapeAudio(now);
        }

        void finish(long now) {
            buffer.seal();
            duration = Math.clamp(now - start, 1, TapeAudio.MAX_NANOS);
        }

        @Override
        public void step(long now) {
            if (cancelled || result != null || submitted) return;
            long sealedDuration = duration;
            try {
                for (int count = 0; count < 256; count++) {
                    var frame = buffer.poll();
                    if (frame == null) break;
                    audio.add(frame);
                }
                if (sealedDuration < 0 || cancelled) return;
                var raw = audio;
                audio = null;
                if (raw.isEmpty()) result = new CaptureResult(null, false);
                else {
                    submitted = true;
                    encoder.execute(() -> encode(raw, sealedDuration));
                }
            } catch (RuntimeException failure) {
                fail(failure);
            }
        }

        private void encode(TapeAudio raw, long sealedDuration) {
            try {
                if (!cancelled) {
                    var recording = raw.encode(api, match, item, operator, sealedDuration, () -> cancelled);
                    result = new CaptureResult(recording, false);
                }
            } catch (CancellationException ignored) {
                // The owning operation was discarded.
            } catch (RuntimeException | LinkageError failure) {
                fail(failure);
            }
        }

        private void fail(Throwable failure) {
            buffer.seal();
            audio = null;
            result = new CaptureResult(null, true);
            if (!cancelled) Veiled.LOGGER.warn("Tape encoding failed in match {}", match, failure);
        }

        @Override
        public void discard() {
            cancelled = true;
            buffer.seal();
        }
    }

    private final class Playback implements Work {
        private final UUID item;
        private final long revision;
        private final TapeAudio.Recording recording;
        private final long deadline;
        private boolean started;
        private long start;
        private int next;
        private volatile boolean finished;
        private volatile boolean failed;

        Playback(UUID item, long revision, TapeAudio.Recording recording, long now) {
            this.item = item;
            this.revision = revision;
            this.recording = recording;
            deadline = now + PLAYBACK_START_TIMEOUT_NANOS;
        }

        @Override
        public void step(long now) {
            if (finished) return;
            if (!started) {
                if (send(0)) {
                    started = true;
                    start = now;
                    next = 1;
                } else if (now - deadline >= 0) {
                    failed = true;
                    finished = true;
                }
                return;
            }
            long elapsed = now - start;
            if (elapsed >= recording.frames().size() * TapeAudio.FRAME_NANOS + PLAYBACK_DRAIN_NANOS) {
                finished = true;
                return;
            }
            int frame = (int) (elapsed / TapeAudio.FRAME_NANOS);
            if (frame >= next && frame < recording.frames().size()) {
                send(frame);
                next = frame + 1;
            }
        }

        private boolean send(int frame) {
            return DeviceVoiceRouting.playback(server, match, item, revision, frame, recording.frames().get(frame));
        }
    }

    private final UUID server;
    private final UUID match;
    private final TapeRecordingStore storage;
    private final Map<UUID, Active> active = new HashMap<>();
    private final Map<UUID, Vec3> positioned = new HashMap<>();
    private final ScheduledThreadPoolExecutor sampler = new ScheduledThreadPoolExecutor(1,
        Thread.ofPlatform().daemon().name("Veiled-Tape-Sampler").factory());
    private final ThreadPoolExecutor encoder = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(MAX_ACTIVE), Thread.ofPlatform().daemon().name("Veiled-Tape-Encoder").factory());
    private volatile List<Work> jobs = List.of();
    private long revision;
    private boolean workerStarted;

    MatchTapeRecorders(UUID server, UUID match) {
        this.server = Objects.requireNonNull(server);
        this.match = Objects.requireNonNull(match);
        storage = new TapeRecordingStore(match);
    }

    boolean use(ServerPlayer player, MatchItem item, boolean playback) {
        if (sampler.isShutdown() || !match.equals(item.matchId()) || item.kind() != ItemKind.TAPE_RECORDER
                || !(item.location() instanceof ItemLocation.Placed
                    || item.location() instanceof ItemLocation.Held held && held.playerId().equals(player.getUUID()))) {
            return false;
        }

        var running = active.get(item.id());
        if (running != null && (running.operator() != player || running.itemRevision() != item.revision())) {
            stop(running);
            publishJobs();
            running = null;
        }
        if (running != null) {
            if (playback && running.work() instanceof Playback) {
                stop(running);
                publishJobs();
                feedback(player, "stopped");
            } else if (!playback && running.work() instanceof Capture capture && capture.duration < 0) {
                finalizeCapture(running, capture, System.nanoTime());
            } else {
                feedback(player, "busy");
            }
            return true;
        }

        var recording = playback ? storage.get(item.id()) : null;
        var api = DeviceVoiceRouting.codecApi(server);
        if (active.size() >= MAX_ACTIVE) feedback(player, "busy");
        else if (playback && recording == null) feedback(player, "empty");
        else if (!playback && !storage.canRecord(item.id())) feedback(player, "full");
        else if (api == null) feedback(player, "unavailable");
        else {
            long begin = System.nanoTime();
            long generation = ++revision;
            var work = playback ? new Playback(item.id(), generation, recording, begin)
                : new Capture(api, item.id(), player.getUUID(), begin);
            active.put(item.id(), new Active(item.id(), player, item.revision(), generation, work));
            if (!workerStarted) {
                sampler.scheduleAtFixedRate(this::sample, 0, 10, TimeUnit.MILLISECONDS);
                workerStarted = true;
            }
            publishJobs();
            feedback(player, playback ? "playing" : "recording");
        }
        return true;
    }

    void endpoints(Map<UUID, ServerPlayer> players, GameSession session, DeviceMounts mounts,
            Function<Vec3, BlockPos> acousticCell, Map<UUID, BlockPos> endpoints) {
        positioned.clear();
        if (sampler.isShutdown()) return;

        storage.retain(id -> stillExists(session, id));
        long now = System.nanoTime();
        for (var running : List.copyOf(active.values())) {
            var operator = running.operator();
            var mount = mounts.available(running.item());
            boolean controlled = mount == null ? held(operator, session, running)
                : mount.owner().equals(operator.getUUID()) && running.item().equals(session.items().occupant(mount.location()))
                    && session.items().require(running.item()).revision() == running.itemRevision();
            if (players.get(operator.getUUID()) != operator || !controlled) {
                stop(running);
                continue;
            }

            switch (running.work()) {
                case Capture capture -> {
                    var result = capture.result;
                    if (result != null) {
                        stop(running);
                        if (result.failed()) feedback(operator, "failed");
                        else if (result.recording() == null) feedback(operator, "empty");
                        else feedback(operator, storage.save(running.item(), result.recording()) ? "ready" : "full");
                        continue;
                    }
                    if (capture.duration < 0 && now - capture.start >= TapeAudio.MAX_NANOS) {
                        finalizeCapture(running, capture, now);
                    }
                    if (capture.duration >= 0) continue;
                }
                case Playback playback -> {
                    if (playback.finished) {
                        stop(running);
                        feedback(operator, playback.failed ? "unavailable" : "stopped");
                        continue;
                    }
                }
            }

            var heldCell = BlockPos.containing(operator.getEyePosition());
            Vec3 position = mount == null ? Vec3.atCenterOf(heldCell) : mount.audioPoint();
            endpoints.put(running.item(), mount == null ? heldCell : acousticCell.apply(position));
            positioned.put(running.item(), position);
        }
        publishJobs();
    }

    void routes(Map<UUID, AcousticDeviceAudience> audiences, BiFunction<Vec3, Set<UUID>, Set<UUID>> whispers,
            Map<UUID, DeviceVoiceRouting.Route> out) {
        for (var entry : positioned.entrySet()) {
            UUID id = entry.getKey();
            var audience = audiences.get(id);
            if (audience == null) continue;

            var running = active.get(id);
            var position = entry.getValue();
            switch (running.work()) {
                case Capture capture -> out.put(id, DeviceVoiceRouting.Route.recording(running.routeRevision(),
                    audience.speakers(), whispers.apply(position, audience.speakers()), capture.buffer));
                case Playback ignored -> out.put(id, DeviceVoiceRouting.Route.playback(running.routeRevision(),
                    running.operator().getUUID(), audience.listeners(), position,
                    AcousticListeningProfile.PARTICIPANT.maxCost()));
            }
        }
    }

    private static boolean stillExists(GameSession session, UUID item) {
        try {
            var current = session.items().require(item);
            return current.kind() == ItemKind.TAPE_RECORDER && !(current.location() instanceof ItemLocation.Consumed);
        } catch (IllegalArgumentException missing) {
            return false;
        }
    }

    private static boolean held(ServerPlayer player, GameSession session, Active running) {
        for (var hand : InteractionHand.values()) {
            var item = MatchAudioDevices.held(player, hand, session, ItemKind.TAPE_RECORDER);
            if (item != null && item.id().equals(running.item()) && item.revision() == running.itemRevision()) return true;
        }
        return false;
    }

    private void finalizeCapture(Active running, Capture capture, long now) {
        DeviceVoiceRouting.revoke(server, running.item());
        capture.finish(now);
        feedback(running.operator(), "finalizing");
    }

    private void stop(Active running) {
        running.work().discard();
        DeviceVoiceRouting.revoke(server, running.item());
        active.remove(running.item());
    }

    void remove(UUID item) {
        var running = active.get(item);
        if (running != null) {
            stop(running);
            publishJobs();
        }
    }

    private void sample() {
        long now = System.nanoTime();
        for (var job : jobs) job.step(now);
    }

    private void publishJobs() {
        jobs = active.values().stream().map(Active::work).toList();
    }

    private static void feedback(ServerPlayer player, String key) {
        MatchAudioDevices.feedback(player, TEXT + key);
    }

    @Override
    public void close() {
        if (sampler.isShutdown()) return;
        sampler.shutdownNow();
        active.values().forEach(operation -> operation.work().discard());
        jobs = List.of();
        active.clear();
        positioned.clear();
        storage.clear();
        encoder.shutdownNow();
    }
}
