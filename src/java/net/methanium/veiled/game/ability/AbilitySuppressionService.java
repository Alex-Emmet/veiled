package net.methanium.veiled.game.ability;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.status.StatusExpiry;

public final class AbilitySuppressionService {
    private final GameSession session;
    private final List<AbilitySuppression> suppressions = new ArrayList<>();

    public AbilitySuppressionService(GameSession session) { this.session = session; }

    public void apply(AbilitySuppression suppression) {
        session.player(suppression.target());
        if (!suppressions.contains(suppression)) suppressions.add(suppression);
        session.audit("ability_suppression", suppression.toString());
    }

    public boolean blocked(GamePlayer owner, AbilityInstance ability) {
        return suppressions.stream().anyMatch(suppression -> suppression.target().equals(owner.id())
            && suppression.roleGeneration() == ability.roleGeneration() && suppression.kind().matches(ability)
            && (suppression.abilityInstanceIds().isEmpty() || suppression.abilityInstanceIds().contains(ability.instanceId())));
    }

    public void expire(StatusExpiry expiry) {
        suppressions.removeIf(suppression -> suppression.expiry() == expiry);
    }
}
