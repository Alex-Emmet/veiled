package net.methanium.veiled.game.content.core.rules;

import java.util.Map;
import java.util.Optional;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationPurpose;
import net.methanium.veiled.game.mechanics.meeting.VoteObservationRule;

public final class CoreVoteObservations {
    private CoreVoteObservations() {}

    public static Map<String, VoteObservationRule> declarations() {
        return Map.of("provocateur", (session, nominee, voter) -> nominee.alive()
            ? Optional.of(new VoteObservationRule.RegistrationQuery(nominee.id(), RegistrationPurpose.INFORMATION,
                "provocateur_vote_registration")) : Optional.empty());
    }
}
