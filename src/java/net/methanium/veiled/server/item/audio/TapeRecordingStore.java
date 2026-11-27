package net.methanium.veiled.server.item.audio;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

final class TapeRecordingStore {
    static final int MAX_RECORDINGS = 8;
    static final int MAX_BYTES = 8 * 1024 * 1024;

    private final UUID match;
    private final Map<UUID, TapeAudio.Recording> tapes = new HashMap<>();
    private int usedBytes;

    TapeRecordingStore(UUID match) {
        this.match = match;
    }

    boolean canRecord(UUID item) {
        return tapes.containsKey(item) || tapes.size() < MAX_RECORDINGS && usedBytes < MAX_BYTES;
    }

    boolean save(UUID item, TapeAudio.Recording tape) {
        if (!match.equals(tape.match()) || !item.equals(tape.item())
                || tape.bytes() <= 0 || tape.bytes() > TapeAudio.MAX_RECORDING_BYTES) return false;
        var previous = tapes.get(item);
        int after = usedBytes - (previous == null ? 0 : previous.bytes()) + tape.bytes();
        if (after > MAX_BYTES || previous == null && tapes.size() >= MAX_RECORDINGS) return false;

        tapes.put(item, tape);
        usedBytes = after;
        return true;
    }

    TapeAudio.Recording get(UUID item) {
        return tapes.get(item);
    }

    void retain(Predicate<UUID> predicate) {
        var entries = tapes.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            if (predicate.test(entry.getKey())) continue;
            usedBytes -= entry.getValue().bytes();
            entries.remove();
        }
    }

    void clear() {
        tapes.clear();
        usedBytes = 0;
    }
}
