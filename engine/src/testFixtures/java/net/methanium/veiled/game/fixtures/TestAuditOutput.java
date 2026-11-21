package net.methanium.veiled.game.fixtures;

import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.methanium.veiled.debug.AuditEntry;
import net.methanium.veiled.debug.MatchAuditLog;
import net.methanium.veiled.game.session.contract.MatchAuditOutput;
import net.methanium.veiled.game.session.state.MatchId;

public final class TestAuditOutput implements MatchAuditOutput {
    private final ConcurrentLinkedQueue<AuditEntry> saved = new ConcurrentLinkedQueue<>();

    @Override
    public PreparedWrite prepare(MatchId matchId, long seed, MatchAuditLog log) {
        List<AuditEntry> captured = List.copyOf(log.entries());
        return () -> saved.addAll(captured);
    }

    public List<AuditEntry> savedEntries() {
        return List.copyOf(saved);
    }
}
