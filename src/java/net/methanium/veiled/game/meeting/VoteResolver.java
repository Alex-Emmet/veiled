package net.methanium.veiled.game.meeting;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

public final class VoteResolver {
    public VoteResolution resolve(GameSession session, VoteResolutionInput input) {
        Map<UUID, Boolean> baseVotes = new LinkedHashMap<>();
        for (var entry : input.lockedIntents().entrySet()) {
            GamePlayer voter = session.player(entry.getKey());
            boolean yes = entry.getValue() == VoteIntent.YES;
            baseVotes.put(voter.id(), yes && (voter.alive() || voter.voting().consumeDeadYes()));
        }

        VoteResolutionContext context = new VoteResolutionContext(
            session, input.nominee(), Map.copyOf(baseVotes));
        Map<UUID, Boolean> effectiveVotes = new LinkedHashMap<>(baseVotes);
        for (GamePlayer player : input.players()) {
            boolean value = baseVotes.getOrDefault(player.id(), false);
            if (player.role() != null) {
                for (VoteModifier modifier : player.role().definition().voteModifiers()) {
                    value = modifier.modify(player.id(), value, context);
                }
            }
            effectiveVotes.put(player.id(), value);
        }

        int yesCount = (int) effectiveVotes.values().stream().filter(Boolean::booleanValue).count();
        int living = (int) input.players().stream().filter(GamePlayer::alive).count();
        return new VoteResolution(Map.copyOf(baseVotes), Map.copyOf(effectiveVotes), yesCount, (living + 1) / 2);
    }
}
