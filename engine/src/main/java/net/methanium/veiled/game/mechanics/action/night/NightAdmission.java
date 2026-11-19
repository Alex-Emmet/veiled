package net.methanium.veiled.game.mechanics.action.night;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.action.intent.LockedNightAction;
import net.methanium.veiled.game.mechanics.action.intent.NightSelection;
import net.methanium.veiled.game.session.state.GameSession;

final class NightAdmission {
    private final Map<UUID, LockedNightAction> actions = new HashMap<>();
    private final Set<UUID> committed = new HashSet<>();
    private List<LockedNightAction> admitted = List.of();

    boolean contains(LockedNightAction action) {
        return action.selection() != null && action.equals(actions.get(action.selection().selectionId()));
    }

    boolean contains(NightSelection selection, AbilityIntent intent) {
        return selection != null && selection.intent().equals(intent) && actions.containsKey(selection.selectionId());
    }

    LockedNightAction captured(NightSelection selection) { return actions.get(selection.selectionId()); }
    List<LockedNightAction> admitted() { return admitted; }
    void register(NightSelection selection, LockedNightAction action) { actions.put(selection.selectionId(), action); }
    boolean commitOnce(LockedNightAction action) { return committed.add(action.selection().selectionId()); }

    List<LockedNightAction> admit(GameSession session, List<NightSelection> frozen) {
        admitted = frozen.stream().filter(selection -> selection.eligible(session)).map(selection -> {
            var action = selection.lock(session);
            register(selection, action);
            return action;
        }).toList();
        return admitted;
    }

    void reset() { actions.clear(); committed.clear(); admitted = List.of(); }
}
