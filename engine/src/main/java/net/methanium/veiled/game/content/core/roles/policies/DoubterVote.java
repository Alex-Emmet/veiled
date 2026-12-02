package net.methanium.veiled.game.content.core.roles.policies;

import java.util.UUID;

import net.methanium.veiled.game.mechanics.death.rules.DeathInterception;
import net.methanium.veiled.game.mechanics.death.rules.DeathInterceptor;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesVoteRule;
import net.methanium.veiled.game.mechanics.meeting.VoteModifier;

public final class DoubterVote {
    private DoubterVote() {}


    public static VoteModifier doubterVote() {
        return lock -> new FirstYesVoteRule(lock.voter().id(), lock.voter().id(),
            "doubter:" + lock.voter().id(), "doubter_vote", lock.session().round(), 10);
    }
}
