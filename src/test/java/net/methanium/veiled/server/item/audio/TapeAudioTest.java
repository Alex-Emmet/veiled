package net.methanium.veiled.server.item.audio;

import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.opus.OpusDecoder;
import de.maxhenkel.voicechat.api.opus.OpusEncoder;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import net.methanium.veiled.infrastructure.voice.DeviceVoiceRouting.MicrophoneFrame;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class TapeAudioTest {
    private static final long START = 17_000;
    private final UUID match = UUID.randomUUID();
    private final UUID item = UUID.randomUUID();
    private final UUID operator = UUID.randomUUID();
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final UUID connection = UUID.randomUUID();

    @Test
    void reordersAndDeduplicatesPacketsWhileMixingSpeakersAndLeavingSilenceForLoss() {
        var audio = new TapeAudio(START);
        audio.add(frame(first, connection, 2, 32, (byte) 20));
        audio.add(frame(first, connection, 0, 30, (byte) 60));
        audio.add(frame(first, connection, 0, 30, (byte) 80));
        audio.add(frame(second, UUID.randomUUID(), 0, 11, (byte) 40));
        audio.add(frame(second, UUID.randomUUID(), 1, 11, (byte) 127));

        var result = audio.encode(codec(false), match, item, operator, 4 * TapeAudio.FRAME_NANOS, () -> false);

        assertEquals(List.of(50, 0, 20), result.frames().stream().map(frame -> (int) frame[0]).toList());
        assertEquals(Set.of(first, second), result.speakers());
        assertEquals(operator, result.operator());
        assertEquals(3, result.bytes());
    }

    @Test
    void excludesPacketsBeyondDurationAndHonorsCancellationAndEncoderFailure() {
        var audio = new TapeAudio(START);
        audio.add(frame(first, connection, 1, 10, (byte) 80));
        audio.add(frame(second, UUID.randomUUID(), TapeAudio.MAX_FRAMES, 0, (byte) 60));

        assertNull(audio.encode(codec(false), match, item, operator, TapeAudio.FRAME_NANOS, () -> false));
        assertThrows(CancellationException.class,
            () -> audio.encode(codec(false), match, item, operator, TapeAudio.MAX_NANOS, () -> true));
        assertThrows(IllegalStateException.class,
            () -> audio.encode(codec(true), match, item, operator, TapeAudio.MAX_NANOS, () -> false));
    }

    @Test
    void storageRejectsOldMatchAndWrongItemAndPreservesReplacedContentOnExhaustion() {
        var storage = new TapeRecordingStore(match);
        var previous = recording(match, item, 1);
        assertTrue(storage.save(item, previous));
        assertFalse(storage.save(item, recording(UUID.randomUUID(), item, 1)));
        assertFalse(storage.save(item, recording(match, UUID.randomUUID(), 1)));

        for (int i = 0; i < 3; i++) {
            UUID filled = UUID.randomUUID();
            assertTrue(storage.save(filled, recording(match, filled, TapeAudio.MAX_RECORDING_BYTES)));
        }
        UUID last = UUID.randomUUID();
        assertTrue(storage.save(last, recording(match, last, TapeAudio.MAX_RECORDING_BYTES - 1)));
        assertFalse(storage.save(item, recording(match, item, 2)));
        assertSame(previous, storage.get(item));

        storage.retain(id -> !id.equals(last));
        assertTrue(storage.save(item, recording(match, item, 2)));
        storage.clear();
        assertNull(storage.get(item));
    }

    private TapeAudio.Recording recording(UUID recordedMatch, UUID recordedItem, int bytes) {
        return new TapeAudio.Recording(recordedMatch, recordedItem, operator, Set.of(first), List.of(new byte[] {1}), bytes);
    }

    private static MicrophoneFrame frame(UUID speaker, UUID channel, int frame, long sequence, byte sample) {
        return new MicrophoneFrame(speaker, channel, START + frame * TapeAudio.FRAME_NANOS, sequence, new byte[] {sample});
    }

    private static VoicechatApi codec(boolean failWrite) {
        return (VoicechatApi) Proxy.newProxyInstance(VoicechatApi.class.getClassLoader(), new Class<?>[] {VoicechatApi.class},
            (proxy, method, arguments) -> switch (method.getName()) {
                case "createDecoder" -> new TestCodec(false);
                case "createEncoder" -> new TestCodec(failWrite);
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    private record TestCodec(boolean failWrite) implements OpusEncoder, OpusDecoder {
        @Override
        public byte[] encode(short[] pcm) {
            if (failWrite) throw new IllegalStateException("Encoder failed");
            return new byte[] {(byte) pcm[0]};
        }

        @Override
        public short[] decode(byte[] opus) {
            if (opus[0] == 127) throw new IllegalArgumentException("Corrupted packet");
            var samples = new short[TapeAudio.SAMPLES];
            Arrays.fill(samples, opus[0]);
            return samples;
        }

        @Override public short[][] decode(byte[] opus, int frames) { throw new UnsupportedOperationException(); }
        @Override public void resetState() {}
        @Override public boolean isClosed() { return false; }
        @Override public void close() {}
    }
}
