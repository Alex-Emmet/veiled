package net.methanium.veiled.server.item.audio;

import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.opus.OpusEncoderMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.infrastructure.voice.DeviceVoiceRouting.MicrophoneFrame;

final class TapeAudio {
    static final long FRAME_NANOS = TimeUnit.MILLISECONDS.toNanos(20);
    static final int MAX_FRAMES = 3_000;
    static final long MAX_NANOS = MAX_FRAMES * FRAME_NANOS;
    static final int SAMPLES = 960;
    static final int MAX_RECORDING_BYTES = 2 * 1024 * 1024;
    private static final int MAX_SCRATCH_BYTES = 8 * 1024 * 1024;
    private static final int MAX_TRACKS = 32;
    private static final int MAX_PACKETS = MAX_FRAMES * 12;
    private static final int JITTER_FRAMES = 6;
    private static final int MAX_OPUS_PACKET_BYTES = 1_275;

    record Recording(UUID match, UUID item, UUID operator, Set<UUID> speakers, List<byte[]> frames, int bytes) {
        Recording {
            speakers = Set.copyOf(speakers);
            frames = List.copyOf(frames);
        }
    }

    private record Packet(int arrivalFrame, byte[] opus) {}
    private record Track(UUID speaker, TreeMap<Long, Packet> packets) {}

    private final long startedAt;
    private final Map<UUID, Track> tracks = new HashMap<>();
    private int bytes;
    private int packets;

    TapeAudio(long startedAt) {
        this.startedAt = startedAt;
    }

    void add(MicrophoneFrame frame) {
        long elapsed = frame.receivedAtNanos() - startedAt;
        if (elapsed < 0 || elapsed >= MAX_NANOS || frame.sequence() < 0) return;
        var opus = frame.opus();
        if (opus.length == 0 || opus.length > MAX_OPUS_PACKET_BYTES) return;
        var track = tracks.get(frame.connectionId());
        if (track == null) {
            if (tracks.size() >= MAX_TRACKS) return;
            track = new Track(frame.speaker(), new TreeMap<>());
            tracks.put(frame.connectionId(), track);
        }
        if (!track.speaker().equals(frame.speaker()) || track.packets().containsKey(frame.sequence())) return;
        if (bytes + opus.length > MAX_SCRATCH_BYTES || packets >= MAX_PACKETS) {
            throw new IllegalStateException("Tape capture capacity exhausted");
        }
        track.packets().put(frame.sequence(), new Packet((int) (elapsed / FRAME_NANOS), opus));
        bytes += opus.length;
        packets++;
    }

    boolean isEmpty() {
        return packets == 0;
    }

    Recording encode(VoicechatApi api, UUID match, UUID item, UUID operator, long duration, BooleanSupplier cancelled) {
        int length = (int) Math.clamp(Math.ceilDiv(duration, FRAME_NANOS), 1, MAX_FRAMES);
        int[] mix = new int[length * SAMPLES];
        int[] contributors = new int[length];
        Set<UUID> speakers = new HashSet<>();
        int last = -1;

        for (var track : tracks.values()) {
            checkCancelled(cancelled);
            var decoder = api.createDecoder();
            int previous = -1;
            long previousSequence = -1;
            boolean used = false;
            try {
                for (var entry : track.packets().entrySet()) {
                    checkCancelled(cancelled);
                    long sequence = entry.getKey();
                    var packet = entry.getValue();
                    if (packet.arrivalFrame() >= length) continue;

                    int slot = slot(previous, previousSequence, sequence, packet.arrivalFrame());
                    if (slot >= length) break;
                    if (previous >= 0 && sequence != previousSequence + 1) decoder.resetState();
                    previous = slot;
                    previousSequence = sequence;
                    short[] audio;
                    try {
                        audio = decoder.decode(packet.opus());
                    } catch (RuntimeException invalidPacket) {
                        decoder.resetState();
                        continue;
                    }
                    if (audio == null || audio.length != SAMPLES) {
                        decoder.resetState();
                        continue;
                    }
                    int offset = slot * SAMPLES;
                    for (int sample = 0; sample < SAMPLES; sample++) mix[offset + sample] += audio[sample];
                    contributors[slot]++;
                    last = Math.max(last, slot);
                    used = true;
                }
            } finally {
                decoder.close();
            }
            if (used) speakers.add(track.speaker());
        }

        if (last < 0) return null;
        var encoded = new ArrayList<byte[]>(last + 1);
        var encoder = api.createEncoder(OpusEncoderMode.VOIP);
        var pcm = new short[SAMPLES];
        int totalBytes = 0;
        try {
            for (int frame = 0; frame <= last; frame++) {
                checkCancelled(cancelled);
                int voices = Math.max(contributors[frame], 1);
                int offset = frame * SAMPLES;
                for (int sample = 0; sample < SAMPLES; sample++) pcm[sample] = (short) (mix[offset + sample] / voices);

                byte[] opus = encoder.encode(pcm);
                if (opus == null || opus.length == 0 || opus.length > MAX_OPUS_PACKET_BYTES
                        || totalBytes + opus.length > MAX_RECORDING_BYTES) {
                    throw new IllegalStateException("Tape encoding exceeded its storage limit");
                }
                encoded.add(opus);
                totalBytes += opus.length;
            }
        } finally {
            encoder.close();
        }
        return new Recording(match, item, operator, speakers, encoded, totalBytes);
    }

    private static int slot(int previous, long previousSequence, long sequence, int arrival) {
        if (previous < 0) return arrival;
        long advance = sequence - previousSequence;
        if (advance <= MAX_FRAMES) {
            int expected = previous + (int) advance;
            if (Math.abs(expected - arrival) <= JITTER_FRAMES) return expected;
        }
        return Math.max(previous + 1, arrival);
    }

    private static void checkCancelled(BooleanSupplier cancelled) {
        if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) throw new CancellationException();
    }
}
