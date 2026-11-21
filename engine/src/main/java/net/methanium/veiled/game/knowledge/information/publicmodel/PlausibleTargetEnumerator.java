package net.methanium.veiled.game.knowledge.information.publicmodel;

import net.methanium.veiled.game.session.state.*;

import java.util.Iterator;
import java.util.List;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.search.PlayerCombinations;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

public final class PlausibleTargetEnumerator {
    private PlausibleTargetEnumerator() {}

    public static ExactWork<List<AbilityTarget>> beginEnumeration(
            GameSession session, GamePlayer actor, AbilityInstance ability, TargetSpec spec) {
        var players = session.playersBySeat().stream().map(GamePlayer::id).toList();
        Iterator<AbilityTarget> candidates = switch (spec.kind()) {
            case NONE -> List.<AbilityTarget>of(new AbilityTarget.NoTarget()).iterator();
            case PLAYER -> players.stream().map(id -> (AbilityTarget) new AbilityTarget.PlayerTarget(id)).iterator();
            case PLAYER_LIST -> new Iterator<AbilityTarget>() {
                private final int maximum = Math.min(spec.maximumPlayers(), players.size());
                private int size = spec.minimumPlayers();
                private PlayerCombinations current = size <= maximum ? new PlayerCombinations(players, size) : null;

                @Override
                public boolean hasNext() {
                    while (current != null && !current.hasNext()) {
                        size++;
                        current = size <= maximum ? new PlayerCombinations(players, size) : null;
                    }
                    return current != null;
                }

                @Override
                public AbilityTarget next() {
                    if (!hasNext()) throw new java.util.NoSuchElementException();
                    return new AbilityTarget.PlayerListTarget(current.next());
                }
            };
            default -> java.util.Collections.<AbilityTarget>emptyIterator();
        };
        return DomainSearch.filter(candidates,
            target -> ExactWork.once(() -> AbilityTargetValidator.valid(session, actor, ability, spec, target)),
            java.util.function.Function.identity());
    }
}
