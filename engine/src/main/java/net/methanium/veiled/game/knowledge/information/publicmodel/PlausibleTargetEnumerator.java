package net.methanium.veiled.game.knowledge.information.publicmodel;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.participant.player.GamePlayer;

public final class PlausibleTargetEnumerator {
    private PlausibleTargetEnumerator() {}

    public static List<AbilityTarget> enumerate(GameSession session, GamePlayer actor,
            AbilityInstance ability, TargetSpec spec) {
        List<AbilityTarget> candidates = new ArrayList<>();
        switch (spec.kind()) {
            case NONE -> candidates.add(new AbilityTarget.NoTarget());
            case PLAYER -> session.playersBySeat().forEach(player ->
                candidates.add(new AbilityTarget.PlayerTarget(player.id())));
            case PLAYER_LIST -> {
                List<UUID> players = session.playersBySeat().stream().map(GamePlayer::id).toList();
                for (int size = spec.minimumPlayers(); size <= spec.maximumPlayers(); size++) {
                    combinations(players, size, 0, new ArrayList<>(), candidates);
                }
            }
            default -> { return List.of(); }
        }
        return candidates.stream().filter(target ->
            AbilityTargetValidator.valid(session, actor, ability, spec, target)).toList();
    }

    private static void combinations(List<UUID> players, int required, int start,
            List<UUID> current, List<AbilityTarget> output) {
        if (current.size() == required) {
            output.add(new AbilityTarget.PlayerListTarget(current));
            return;
        }
        for (int index = start; index < players.size(); index++) {
            List<UUID> next = new ArrayList<>(current);
            next.add(players.get(index));
            combinations(players, required, index + 1, next, output);
        }
    }
}
