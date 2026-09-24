package net.methanium.veiled.game.information;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityTargetValidator;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.player.GamePlayer;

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
