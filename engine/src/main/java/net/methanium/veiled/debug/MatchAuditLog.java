package net.methanium.veiled.debug;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.List;


public final class MatchAuditLog {
    private final List<AuditEntry> entries =
        new ArrayList<>();

    public void record(long tick, int round, net.methanium.veiled.game.session.state.MatchPhase phase, String type, String data) {
        entries.add(new AuditEntry(tick, round, phase == null ? "NONE" : phase.name(), type, data));
    }

    public List<AuditEntry> entries() {
        return List.copyOf(entries);
    }

}
