package net.methanium.veiled.game.meeting;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleModifierBinding;

public final class VoteResolver {
    public VoteResolution resolve(GameSession session, VoteResolutionInput input) {
        Map<UUID, Boolean> baseVotes = new LinkedHashMap<>();
        for (var entry : input.lockedIntents().entrySet()) {
            GamePlayer voter = session.player(entry.getKey());
            boolean yes = entry.getValue() == VoteIntent.YES;
            boolean eligibleYes = yes && (voter.alive() || voter.voting().consumeDeadYes());
            baseVotes.put(voter.id(), eligibleYes);
        }

        VoteResolutionContext context = new VoteResolutionContext(
            session, input.nominee(), Map.copyOf(baseVotes));
        Map<UUID, Boolean> effectiveVotes = new LinkedHashMap<>();
        for (GamePlayer player : input.players()) {
            boolean value = baseVotes.getOrDefault(player.id(), false);
            if (player.role() != null) {
                for (RoleModifierBinding<VoteModifier> binding : player.role().definition().voteModifiers()) {
                    if (binding.active(session, player)) value = binding.modifier().modify(player.id(), value, context);
                }
            }
            effectiveVotes.put(player.id(), value);
        }

        int yesCount = (int) effectiveVotes.values().stream().filter(Boolean::booleanValue).count();
        int living = (int) input.players().stream().filter(GamePlayer::alive).count();
        return new VoteResolution(Map.copyOf(baseVotes), Map.copyOf(effectiveVotes), yesCount, (living + 1) / 2);
    }
}
