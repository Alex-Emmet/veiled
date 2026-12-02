package net.methanium.veiled.network.projection.gameplay;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.content.core.roles.state.HitmanContract;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleFamilies;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.network.view.gameplay.participant.BadTeamMemberView;
import net.methanium.veiled.network.view.gameplay.participant.RolePrivateState;

final class PrivateRoleProjector {
    private static final String ADDER_POISON = "adder_poison";

    private enum Source { ACTUAL, APPARENT, NONE }

    private record Identity(String actual, String apparent, boolean lunatic) {
        Source source(String role) {
            if (lunatic && apparent.equals(role)) return Source.APPARENT;
            return actual.equals(role) ? Source.ACTUAL : Source.NONE;
        }
    }

    private record Hitman(List<String> targets, List<String> completed) {}
    private record Adder(List<UUID> poisoned, List<UUID> lethal) {}

    private PrivateRoleProjector() {}

    static RolePrivateState project(GameSession session, GamePlayer viewer) {
        var identity = new Identity(viewer.role().definition().id(), viewer.role().apparentDefinition().id(),
            session.selectedRoles().actual(viewer.id(), "lunatic"));
        var hitman = hitman(session, viewer.id(), identity);
        var adder = adder(session, viewer.id(), identity.source("adder"));
        return new RolePrivateState(hitman.targets(), hitman.completed(), hunterTrophies(session, viewer.id(), identity.source("hunter")),
            plaguePlayers(session, viewer.id(), identity.source("plaguebearer")), hostessNeighbours(session, viewer, identity),
            adder.poisoned(), adder.lethal(), LunaticViewProjector.forSession(session).decisionsFor(session, viewer.id()),
            session.lunaticObservations().presentedLunaticPlayersFor(viewer.id()));
    }

    static List<BadTeamMemberView> badTeamMembers(GameSession session, GamePlayer viewer) {
        if (session.selectedRoles().actual(viewer.id(), "lunatic")) {
            var team = session.apparentRoles().state(viewer.id()).perceivedTeam;
            return session.playersBySeat().stream().filter(player -> team.containsKey(player.id()))
                .map(player -> new BadTeamMemberView(player.id(), team.get(player.id()))).toList();
        }
        if (viewer.effectiveTeam() != Team.BAD) return List.of();

        return session.playersBySeat().stream()
            .filter(player -> player.role() != null && player.effectiveTeam() == Team.BAD)
            .map(player -> new BadTeamMemberView(player.id(), RoleFamilies.GOON.contains(player.role().definition().id())
                ? RoleArchetype.ACCOMPLICE : player.role().definition().archetype())).toList();
    }

    private static Hitman hitman(GameSession session, UUID viewer, Identity identity) {
        if (!identity.apparent().equals("hitman")) return new Hitman(List.of(), List.of());
        var contract = session.memory().get(CoreMemoryKeys.HITMAN_CONTRACT);
        var targets = contract.map(HitmanContract::targetRoleIds).orElse(List.of());
        if (!session.matchParameters().roleRules().get(CoreRoleRuleSettings.HITMAN_SHOW_PROGRESS)) {
            return new Hitman(targets, List.of());
        }
        var completed = identity.lunatic() ? List.copyOf(session.apparentRoles().state(viewer).completedContracts)
            : contract.map(value -> value.completedRoleIds().stream().sorted().toList()).orElse(List.of());
        return new Hitman(targets, completed);
    }

    private static int hunterTrophies(GameSession session, UUID viewer, Source source) {
        return switch (source) {
            case APPARENT -> session.apparentRoles().state(viewer).hunterTrophies;
            case ACTUAL -> session.memory().getOrDefault(CoreMemoryKeys.HUNTER_TROPHIES, 0);
            case NONE -> -1;
        };
    }

    private static List<UUID> plaguePlayers(GameSession session, UUID viewer, Source source) {
        return switch (source) {
            case APPARENT -> List.copyOf(session.apparentRoles().state(viewer).infected);
            case ACTUAL -> session.playersBySeat().stream()
                .filter(player -> session.statuses().find(player, CoreStatuses.PLAGUE_INFECTED).isPresent())
                .map(GamePlayer::id).toList();
            case NONE -> List.of();
        };
    }

    private static List<UUID> hostessNeighbours(GameSession session, GamePlayer viewer, Identity identity) {
        if (!viewer.alive() || !identity.actual().equals("hostess")) return List.of();
        java.util.function.Predicate<GamePlayer> publiclyAlive = player -> session.presentation().publiclyAlive(player.id());
        var previous = session.seats().previousMatching(viewer, publiclyAlive);
        var next = session.seats().nextMatching(viewer, publiclyAlive);
        return Stream.of(previous.id(), next.id()).filter(id -> !id.equals(viewer.id())).distinct().toList();
    }

    private static Adder adder(GameSession session, UUID viewer, Source source) {
        int round = session.round();
        return switch (source) {
            case NONE -> new Adder(List.of(), List.of());
            case APPARENT -> {
                var poisoned = session.apparentRoles().state(viewer).poisoned;
                yield new Adder(poisoned.entrySet().stream().filter(entry -> entry.getValue() >= round - 1)
                    .map(Map.Entry::getKey).toList(), poisoned.entrySet().stream().filter(entry -> entry.getValue() == round - 1)
                    .map(Map.Entry::getKey).toList());
            }
            case ACTUAL -> {
                var poisoned = session.playersBySeat().stream()
                    .filter(player -> player.alive() && player.statuses().stream().anyMatch(status ->
                        status.definition().equals(CoreStatuses.POISONED) && status.source().actor().equals(viewer)
                            && status.source().abilityId().equals(ADDER_POISON)))
                    .map(GamePlayer::id).toList();
                var lethal = Stream.concat(
                    session.committedEffects().scheduledLethals().stream()
                        .filter(effect -> effect.source().actor().equals(viewer)
                            && effect.source().abilityId().equals(ADDER_POISON) && effect.resolveRound() <= round)
                        .filter(effect -> session.player(effect.target()).alive()).map(effect -> effect.target()),
                    session.ledger().deathsInRound(round).stream()
                        .filter(death -> !session.presentation().publiclyAlive(death.victim()))
                        .filter(death -> death.sources().stream().anyMatch(deathSource ->
                            viewer.equals(deathSource.actor()) && deathSource.abilityId().equals(ADDER_POISON)))
                        .map(DeathRecord::victim)).distinct().toList();
                yield new Adder(poisoned, lethal);
            }
        };
    }
}
