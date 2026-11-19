package net.methanium.veiled.debug;

import net.methanium.veiled.game.session.state.*;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.game.session.state.MatchId;

public final class InMemoryMatchAuditStore extends MatchAuditStore {
    private final List<AuditEntry> entries = new ArrayList<>();

    public InMemoryMatchAuditStore() { super(null); }

    @Override public void save(long seed, MatchAuditLog log) { entries.addAll(log.entries()); }
    @Override public void save(MatchId matchId, long seed, MatchAuditLog log) { entries.addAll(log.entries()); }
    @Override public void save(Path path, MatchAuditLog log) { entries.addAll(log.entries()); }
    @Override public void save(Path path, List<AuditEntry> entries) { this.entries.addAll(entries); }
    @Override public PreparedWrite prepare(MatchId matchId, long seed, MatchAuditLog log) {
        var snapshot = log.entries();
        return () -> entries.addAll(snapshot);
    }

    public List<AuditEntry> entries() { return List.copyOf(entries); }
}
