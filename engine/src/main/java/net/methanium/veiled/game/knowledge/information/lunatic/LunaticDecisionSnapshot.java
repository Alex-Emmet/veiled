package net.methanium.veiled.game.knowledge.information.lunatic;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;

public record LunaticDecisionSnapshot(LunaticDecisionKey key, String apparentAbilityId, String actionNameKey,
        String presentationId, NightDecisionState state, AbilityTarget target, List<UUID> killBadgeTargets,
        boolean locked, DecisionOrigin origin, long revision) {
    public LunaticDecisionSnapshot {
        Objects.requireNonNull(key);
        Objects.requireNonNull(state);
        Objects.requireNonNull(origin);
        killBadgeTargets = List.copyOf(killBadgeTargets);
        if ((state == NightDecisionState.SELECTED) != (target != null)) throw new IllegalArgumentException("Decision target mismatch");
        if (state != NightDecisionState.SELECTED && !killBadgeTargets.isEmpty()) throw new IllegalArgumentException("Unselected badges");
    }

    public boolean sameInput(LunaticDecisionSnapshot other) {
        return other != null && state == other.state && Objects.equals(target, other.target)
            && apparentAbilityId.equals(other.apparentAbilityId) && actionNameKey.equals(other.actionNameKey)
            && presentationId.equals(other.presentationId) && killBadgeTargets.equals(other.killBadgeTargets);
    }
}
