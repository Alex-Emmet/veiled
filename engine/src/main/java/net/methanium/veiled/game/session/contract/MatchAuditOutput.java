package net.methanium.veiled.game.session.contract;

import java.io.IOException;
import net.methanium.veiled.debug.MatchAuditLog;
import net.methanium.veiled.game.session.state.MatchId;

public interface MatchAuditOutput {
    @FunctionalInterface
    interface PreparedWrite { void save() throws IOException; }
    PreparedWrite prepare(MatchId matchId, long seed, MatchAuditLog log);
}
