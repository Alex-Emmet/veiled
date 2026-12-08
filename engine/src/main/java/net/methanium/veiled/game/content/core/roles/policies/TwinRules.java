package net.methanium.veiled.game.content.core.roles.policies;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.history.semantics.RuleCommitmentFact;
import net.methanium.veiled.game.history.role.HistoricalIdentity;
import net.methanium.veiled.game.mechanics.win.rules.WinBlocker;
import net.methanium.veiled.game.session.state.GameSession;

public final class TwinRules {
    private TwinRules() {}

    public record TwinPair(UUID good, UUID evil) implements RuleCommitmentFact {}

    public static List<WinBlocker> blockers(GameSession session) {
        var blockers = new ArrayList<WinBlocker>();
        for (var pair : session.ledger().factValues(TwinPair.class)) {
            var good = session.player(pair.good());
            var evil = session.player(pair.evil());
            if (good.alive() && evil.alive() && good.role().definition().id().equals("good_twin")
                    && evil.role().definition().id().equals("evil_twin")) {
                blockers.add(new WinBlocker("twin_veto", evil.id(), evil.role().definition().id(),
                    evil.role().functionalDefinition().id(), Set.of(), true, HistoricalIdentity.from(evil)));
            }
        }
        return List.copyOf(blockers);
    }
}
