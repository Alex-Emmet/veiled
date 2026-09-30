package net.methanium.veiled.game.meeting;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.game.history.NominationRecord;

public final class NominationPolicy {
    private NominationPolicy() {}

    public enum Rejection {
        NOMINATOR_LIMIT_REACHED,
        NOMINEE_LIMIT_REACHED,
        CONSECUTIVE_NOMINEE,
        PAIR_ALREADY_USED
    }

    public static Optional<Rejection> rejection(List<NominationRecord> history,
            UUID nominator, UUID nominee, GameConfig config) {
        long made = history.stream().filter(record -> record.nominator().equals(nominator)).count();
        if (made >= config.maxNominationsByPlayer()) return Optional.of(Rejection.NOMINATOR_LIMIT_REACHED);

        long received = history.stream().filter(record -> record.nominee().equals(nominee)).count();
        if (received >= config.maxNominationsOfPlayer()) return Optional.of(Rejection.NOMINEE_LIMIT_REACHED);
        if (!history.isEmpty() && history.getLast().nominee().equals(nominee)) {
            return Optional.of(Rejection.CONSECUTIVE_NOMINEE);
        }
        if (history.stream().anyMatch(record -> record.nominator().equals(nominator)
                && record.nominee().equals(nominee))) {
            return Optional.of(Rejection.PAIR_ALREADY_USED);
        }
        return Optional.empty();
    }

    public static int remainingNominations(List<NominationRecord> history, UUID nominator, GameConfig config) {
        long used = history.stream().filter(record -> record.nominator().equals(nominator)).count();
        return Math.max(0, config.maxNominationsByPlayer() - Math.toIntExact(used));
    }
}
