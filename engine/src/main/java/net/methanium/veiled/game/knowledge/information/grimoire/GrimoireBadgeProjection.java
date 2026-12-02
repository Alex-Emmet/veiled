package net.methanium.veiled.game.knowledge.information.grimoire;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;

record GrimoireBadgeProjection(UUID player, UUID sourceAbilityInstanceId, String badgeId) {
    static List<GrimoireBadgeProjection> capture(GameSession session) {
        var badges = new ArrayList<GrimoireBadgeProjection>();
        for (var actor : session.playersBySeat()) {
            for (var ability : actor.abilities()) {
                var target = session.actions().selectedTarget(actor.id(), ability.instanceId());
                if (target == null) continue;
                if (ability.nature() == net.methanium.veiled.game.mechanics.ability.definition.AbilityNature.APPARENT) {
                    for (UUID player : net.methanium.veiled.game.content.role.apparent.ApparentRoleProfiles.killBadgeTargets(
                            session, actor, ability.definition().id(), target)) {
                        badges.add(new GrimoireBadgeProjection(player, ability.instanceId(), "lunatic_kill"));
                    }
                    continue;
                }
                String id = ability.definition().id();
                for (UUID player : targets(session, id, target)) {
                    if (id.equals("adder_poison") && !session.player(player).alive()) continue;
                    badges.add(new GrimoireBadgeProjection(player, ability.instanceId(),
                        ActionPresentationRegistry.badgeIdForAbility(id)));
                }
            }
            for (var decision : session.collectiveNightActions().viewsFor(actor.id())) {
                if (decision.target() == null) continue;
                for (UUID player : decision.target().explicitPlayers()) {
                    badges.add(new GrimoireBadgeProjection(player, decision.instanceId(), "kill"));
                }
            }
            if (actor.alive() && actor.role().definition().id().equals("hostess")) {
                for (var neighbour : List.of(session.seats().previousAlive(actor), session.seats().nextAlive(actor))) {
                    if (!neighbour.id().equals(actor.id())) {
                        badges.add(new GrimoireBadgeProjection(neighbour.id(), null, "hostes_protect"));
                    }
                }
            }
            if (actor.alive()) {
                for (var status : actor.statuses()) {
                    if (status.definition().id().equals("poisoned") && status.source().abilityId().equals("adder_poison")) {
                        badges.add(new GrimoireBadgeProjection(actor.id(),
                            status.appliedRound() == session.round() ? status.source().abilityInstanceId() : null, "adder_poison"));
                    }
                }
            }
        }
        for (var effect : session.committedEffects().scheduledLethals()) {
            if (effect.source().abilityId().equals("adder_poison") && effect.resolveRound() <= session.round()
                    && session.player(effect.target()).alive()) {
                badges.add(new GrimoireBadgeProjection(effect.target(), null, "adder_kill"));
            }
        }
        for (var death : session.ledger().deathsInRound(session.round())) {
            if (death.sources().stream().anyMatch(source -> source.abilityId().equals("adder_poison"))) {
                badges.add(new GrimoireBadgeProjection(death.victim(), null, "adder_kill"));
            }
        }
        for (var action : session.ledger().publicActions()) {
            var presentation = ActionPresentationRegistry.forAbility(action.abilityId());
            if (action.round() != session.round() || !ActionPresentationRegistry.MOONCHILD_CHOICE.equals(presentation.id())
                    && presentation.publicSentenceKey().isBlank()) continue;
            for (UUID player : action.target().explicitPlayers()) {
                badges.add(new GrimoireBadgeProjection(player, null,
                    ActionPresentationRegistry.badgeIdForAbility(action.abilityId())));
            }
        }
        var killTargets = badges.stream().filter(badge -> badge.badgeId().equals("adder_kill"))
            .map(GrimoireBadgeProjection::player).collect(java.util.stream.Collectors.toSet());
        badges.removeIf(badge -> badge.badgeId().equals("adder_poison") && killTargets.contains(badge.player()));
        return List.copyOf(badges);
    }

    static List<UUID> targets(GameSession session, String abilityId, AbilityTarget target) {
        var players = target.explicitPlayers();
        if (!abilityId.equals("cartographer_info")) return players;
        if (players.size() != 2) return List.of();
        UUID first = players.getFirst();
        int distance = session.seats().clockwiseDistance(first, players.getLast());
        return session.playersBySeat().stream().filter(player -> player.alive())
            .filter(player -> {
                int offset = session.seats().clockwiseDistance(first, player.id());
                return offset > 0 && offset < distance;
            }).map(player -> player.id()).toList();
    }
}
