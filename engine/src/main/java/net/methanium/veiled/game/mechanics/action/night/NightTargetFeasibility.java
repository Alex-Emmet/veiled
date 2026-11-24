package net.methanium.veiled.game.mechanics.action.night;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.target.TargetFeasibility;
import net.methanium.veiled.game.mechanics.ability.target.TargetSearchInputs;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

final class NightTargetFeasibility {
    private record Search(GamePlayer actor, AbilityInstance ability, TargetSpec spec, int uses, TargetFeasibility work) {
        boolean matches(GamePlayer actor, AbilityInstance ability, TargetSpec spec) {
            return this.actor == actor && this.ability == ability && this.spec.equals(spec) && uses == ability.usesRemaining();
        }
    }

    private final GameSession session;
    private final long workPerTick = Math.max(1, Long.getLong("veiled.resolution.targetChecksPerTick", 1024L));
    private long tick = Long.MIN_VALUE;
    private ResolutionWorkBudget budget;
    private TargetSearchInputs inputs;
    private final Map<UUID, Search> searches = new LinkedHashMap<>();

    NightTargetFeasibility(GameSession session) { this.session = session; }

    TargetFeasibility.State status(GamePlayer actor, AbilityInstance ability, TargetSpec spec) {
        refreshInputs();
        var id = ability.instanceId();
        var search = searches.get(id);
        if (search != null && search.matches(actor, ability, spec)) return search.work().state();

        if (search != null) search.work().cancel();
        var work = AbilityTargetValidator.beginFeasibility(session, actor, ability, spec);
        searches.put(id, new Search(actor, ability, spec, ability.usesRemaining(), work));
        return work.advance(budget);
    }

    void advance() {
        refreshInputs();
        var changed = new java.util.LinkedHashSet<UUID>();
        for (var search : new ArrayList<>(searches.values())) {
            if (search.work().state() != TargetFeasibility.State.PENDING) continue;
            if (search.ability().usesRemaining() != search.uses()
                    || !search.actor().abilities().contains(search.ability())) {
                search.work().cancel();
                searches.remove(search.ability().instanceId());
                continue;
            }
            if (search.work().advance(budget) != TargetFeasibility.State.PENDING) changed.add(search.actor().id());
        }
        changed.forEach(session.views()::publish);
    }

    private void refreshInputs() {
        if (session.currentTick() != tick || budget == null) {
            tick = session.currentTick();
            budget = new ResolutionWorkBudget(workPerTick);
        }
        if (inputs != null && inputs.matches(session)) return;
        clear();
        inputs = new TargetSearchInputs(session);
    }

    void clear() {
        for (var search : searches.values()) search.work().cancel();
        searches.clear();
        inputs = null;
    }
}
