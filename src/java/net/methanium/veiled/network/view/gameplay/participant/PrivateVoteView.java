package net.methanium.veiled.network.view.gameplay.participant;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


public record PrivateVoteView(
    boolean yourTurn,
    long ticksRemaining,
    net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent lockedIntent
) {
    public static PrivateVoteView inactive() {
        return new PrivateVoteView(false, 0, null);
    }
}
