package net.methanium.veiled.game.action;

import java.util.*;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.ability.ActionWindow;
import net.methanium.veiled.server.GameRuleException;

public final class NightResponseService {
    public record Confirmation(boolean required, long revision, boolean confirmed) {}
    private final GameSession session;
    private final Map<UUID, Long> revisions = new HashMap<>();
    public NightResponseService(GameSession session) { this.session = session; }

    public Confirmation confirmation(UUID viewer) {
        var player = session.player(viewer);
        boolean required = session.phase() == MatchPhase.NIGHT_SELECTION && player.alive()
            && (player.abilities().stream().anyMatch(ability -> ability.definition().actionWindow() == ActionWindow.NIGHT
                && session.actions().nightDecisionState(player, ability) != NightDecisionState.NOT_APPLICABLE)
                || !session.collectiveNightActions().viewsFor(viewer).isEmpty()
                || !session.lunaticObservations().deliveredDecisionsFor(viewer, session.round()).isEmpty());
        long revision = revisions.getOrDefault(viewer, 1L);
        return new Confirmation(required, revision, session.actions().nightComplete(player));
    }

    public void contentChanged(UUID viewer) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION) return;
        revisions.put(viewer, Math.incrementExact(revisions.getOrDefault(viewer, 1L)));
        session.views().publish(viewer);
    }

    public void confirm(UUID viewer, int round, long revision) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION || round != session.round()) throw new GameRuleException("NOT_NIGHT");
        if (!session.actions().nightComplete(session.player(viewer))) throw new GameRuleException("NIGHT_CHOICES_INCOMPLETE");
        if (confirmation(viewer).revision() != revision) throw new GameRuleException("NIGHT_INPUT_CHANGED");
        session.views().publish(viewer);
    }
    public void clear() { revisions.clear(); }
}
