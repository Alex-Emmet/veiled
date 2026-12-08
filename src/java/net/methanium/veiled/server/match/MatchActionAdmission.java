package net.methanium.veiled.server.match;

import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.game.session.error.RuleErrorCode;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;

public final class MatchActionAdmission {
    private final Supplier<GameSession> session;
    private final Predicate<GameSession> terminating;
    private final Predicate<GameSession> healthy;
    private final Predicate<GameSession> inputsAllowed;

    public MatchActionAdmission(Supplier<GameSession> session, Predicate<GameSession> terminating,
            Predicate<GameSession> healthy, Predicate<GameSession> inputsAllowed) {
        this.session = session;
        this.terminating = terminating;
        this.healthy = healthy;
        this.inputsAllowed = inputsAllowed;
    }

    private GameSession requireSession(UUID matchId) {
        GameSession active = session.get();
        if (active == null) throw new GameRuleException("NO_ACTIVE_GAME");
        if (active.finished() || active.phase() == MatchPhase.GAME_END || terminating.test(active))
            throw new GameRuleException("MATCH_TERMINATING");
        if (!active.matchId().value().equals(matchId)) throw new GameRuleException("STALE_MATCH");
        if (!healthy.test(active)) throw new GameRuleException("MATCH_FAULTED");
        if (!inputsAllowed.test(active)) {
            throw GameRuleException.of(active.paused() ? RuleErrorCode.MATCH_PAUSED : RuleErrorCode.MATCH_STARTING);
        }
        return active;
    }

    public void nominate(UUID matchId, UUID nominator, UUID nominee) { requireSession(matchId).nominate(nominator, nominee); }
    public void callEarlyEnd(UUID matchId, UUID caller) { requireSession(matchId).callEarlyEnd(caller); }
    public void selectAbility(UUID matchId, UUID actor, UUID abilityInstance, AbilityTarget target) {
        requireSession(matchId).selectAbility(actor, abilityInstance, target);
    }
    public void clearAbilityDecision(UUID matchId, UUID actor, UUID abilityInstance) {
        requireSession(matchId).clearNightDecision(actor, abilityInstance);
    }
    public void passAbility(UUID matchId, UUID actor, UUID abilityInstance) {
        requireSession(matchId).passAbility(actor, abilityInstance);
    }
    public void answerPrompt(UUID matchId, UUID player, UUID prompt, AbilityTarget target) {
        requireSession(matchId).answerPrompt(player, prompt, target);
    }
    public void skipPrompt(UUID matchId, UUID player, UUID prompt) { requireSession(matchId).skipPrompt(player, prompt); }
}
