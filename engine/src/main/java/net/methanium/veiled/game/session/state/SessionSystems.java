package net.methanium.veiled.game.session.state;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.game.session.contract.*;
import net.methanium.veiled.game.session.random.*;

import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.items.item.MatchItemSystems;
import net.methanium.veiled.game.participant.player.GamePlayer;

final class SessionSystems {
    private SessionSystems() {}

    static void resetAbilityUses(java.util.List<GamePlayer> players,
            net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy policy) {
        for (GamePlayer player : players) {
            if (!player.alive()) continue;
            for (var ability : player.abilities()) {
                if (ability.definition().resetPolicy() == policy) ability.resetUses();
            }
        }
    }

    static net.methanium.veiled.game.items.item.model.MorningItemResult beginMorningItems(
            GameSession session, MatchItemSystems items, int day) {
        long tick = session.currentTick();
        items.shop().advancePurchaseDay(day);
        var work = items.prepareMorning(day, tick, () -> incomeBonuses(session));
        return work.advance(items.allowanceForTick(tick)) ? work.completedValue() : null;
    }

    static void finishItemTick(GameSession session, MatchItemSystems items, long tick) {
        var photography = session.photography();
        photography.advanceDevelopment(tick, items.allowanceForTick(tick));
        photography.acknowledgeChangedPhotographItems(
            session.host().synchronizeTransformedItems(session, photography.changedPhotographItems()));
    }

    private static Map<UUID, Boolean> incomeBonuses(GameSession session) {
        Map<UUID, Boolean> incomeBonuses = new java.util.HashMap<>();
        for (GamePlayer player : session.players()) {
            var archetype = player.role().startingDefinition().archetype();
            incomeBonuses.put(player.id(), archetype == net.methanium.veiled.game.content.role.definition.RoleArchetype.BURDENER
                || archetype == net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR);
        }
        return incomeBonuses;
    }

}
