package net.methanium.veiled.game.content.core.roles.state;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.content.core.roles.policies.BorrowableAbilities;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.participant.player.GamePlayer.RoleMutation;
import net.methanium.veiled.game.session.state.GameSession;

final class BorrowedAbilityGrants {
    private final GameSession session;
    private final Set<SelectedRoleState.Borrow> consumed = new HashSet<>();
    private final Map<UUID, SelectedRoleState.Borrow> grants = new LinkedHashMap<>();
    private final Set<UUID> expired = new HashSet<>();

    BorrowedAbilityGrants(GameSession session) { this.session = session; }

    void apply(SelectedRoleState.Borrow grant) {
        if (!consumed.add(grant)) return;
        if (!BorrowableAbilities.IDS.contains(grant.ability())) throw new IllegalArgumentException("Unsupported borrowed ability " + grant.ability());
        var owner = session.player(grant.owner());
        if (!owner.alive() || !owner.role().definition().id().equals("grave_robber")) return;
        var ability = session.newAbilityInstance(owner, session.content().ability(grant.ability()));
        RoleMutation.grant(owner, ability);
        grants.put(ability.instanceId(), grant);
    }

    void expire() {
        for (var entry : List.copyOf(grants.entrySet())) {
            var grant = entry.getValue();
            var owner = session.player(grant.owner());
            if (grant.round() < session.round() || !owner.alive() || !owner.role().definition().id().equals("grave_robber")) {
                session.actions().invalidateAbility(entry.getKey());
                RoleMutation.revoke(owner, entry.getKey());
                grants.remove(entry.getKey());
                expired.add(entry.getKey());
            }
        }
    }

    boolean available(AbilityInstance ability) {
        var grant = grants.get(ability.instanceId());
        return !expired.contains(ability.instanceId()) && (grant == null || grant.round() == session.round());
    }

    boolean available(AbilityInstance ability, int selectedRound) {
        if (available(ability)) return true;
        return session.ledger().factValues(SelectedRoleState.Borrow.class).stream().anyMatch(grant -> grant.round() == selectedRound
            && grant.ability().equals(ability.definition().id())
            && session.ledger().abilityDecisionsInRound(selectedRound).stream().anyMatch(decision ->
                decision.abilityInstanceId().equals(ability.instanceId()) && decision.actor().equals(grant.owner())
                    && decision.kind() == AbilityDecisionRecord.DecisionKind.SELECTED));
    }

    boolean borrowed(AbilityInstance ability) { return grants.containsKey(ability.instanceId()); }
}
