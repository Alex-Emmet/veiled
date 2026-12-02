package net.methanium.veiled.debug;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.List;


public final class MatchAuditLog {
    private final List<AuditEntry> entries =
        new ArrayList<>();
    private long estimatedRetainedBytes;

    public void record(long tick, int round, net.methanium.veiled.game.session.state.MatchPhase phase, String type, String data) {
        String phaseName = phase == null ? "NONE" : phase.name();
        entries.add(new AuditEntry(tick, round, phaseName, type, data));
        estimatedRetainedBytes += 96L + 2L * (phaseName.length() + (type == null ? 0 : type.length())
            + (data == null ? 0 : data.length()));
    }

    public long estimatedRetainedBytes() { return estimatedRetainedBytes; }

    public List<AuditEntry> entries() {
        return List.copyOf(entries);
    }

}
