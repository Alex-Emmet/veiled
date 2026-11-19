package net.methanium.veiled.client.observer;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.game.mechanics.meeting.MeetingDisplaySnapshot;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ObserverPresentationTest {
    private final UUID alice = UUID.randomUUID(), bob = UUID.randomUUID();

    private PublicMatchView view(MatchPhase phase, MeetingState meeting, List<PublicActionView> actions) {
        return new PublicMatchView(UUID.randomUUID(), 1, 1, phase, 2, 0,
            List.of(new PlayerPublicView(alice, "Alice", true, HandState.DOWN, 0),
                new PlayerPublicView(bob, "Bob", true, HandState.DOWN, 1)), actions,
            new RosterConfigurationView(2, 0, 0, 0), new PublicMatchParametersView(), new TableLayoutView(2, 0),
            new MeetingPublicView(meeting, bob, List.of(), 0, 0), new ClientTimingView(1, 1), null, List.of(), false);
    }

    private static String key(Component component) { return ((TranslatableContents) component.getContents()).getKey(); }

    @Test void votingUsesOnlyTheObserverTurnClockAndDistinctNightLabels() {
        assertFalse(ObserverDisplayPolicy.showPhaseCountdown(view(MatchPhase.MEETING, MeetingState.VOTING, List.of())));
        assertTrue(ObserverDisplayPolicy.showPhaseCountdown(view(MatchPhase.MEETING, MeetingState.DISCUSSION, List.of())));
        assertEquals("hud.veiled.observe.phase.night_selection", key(ObserverPhaseText.label(view(MatchPhase.NIGHT_SELECTION, MeetingState.DISCUSSION, List.of()))));
        assertEquals("hud.veiled.observe.phase.night_resolution", key(ObserverPhaseText.label(view(MatchPhase.NIGHT_RESOLUTION, MeetingState.DISCUSSION, List.of()))));
    }

    @Test void ballotUsesCapturedOrderAndDisplayedIntentWhileSettlementHidesTurn() {
        var view = view(MatchPhase.MEETING, MeetingState.VOTING, List.of());
        var locked = List.of(new MeetingDisplaySnapshot.ShownVote(bob, VoteIntent.YES));
        var ballot = new MeetingDisplaySnapshot(7, alice, List.of(bob, alice), locked, alice, 30, false);
        var lines = ObserverMeetingPresenter.lines(view, ballot, 2);
        assertEquals("hud.veiled.observe.ballot.current_voter", key(lines.get(1)));
        assertEquals("hud.veiled.observe.ballot.timer", key(lines.get(2)));
        var order = (TranslatableContents) lines.get(3).getContents();
        assertEquals("Bob, Alice", order.getArgs()[0]);
        var vote = (TranslatableContents) lines.get(4).getContents();
        assertEquals("Bob", vote.getArgs()[0]);
        assertEquals("hud.veiled.observe.ballot.yes", key((Component) vote.getArgs()[1]));
        var settling = new MeetingDisplaySnapshot(7, alice, List.of(bob, alice), locked, null, -1, true);
        var settledLines = ObserverMeetingPresenter.lines(view, settling, -1);
        assertEquals("hud.veiled.observe.ballot.settling", key(settledLines.get(1)));
        assertTrue(settledLines.stream().noneMatch(line -> key(line).equals("hud.veiled.observe.ballot.timer")));
    }

    @Test void publicActionsRemainGroupedByTheirRecordedRound() {
        net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry.initialize();
        var actions = List.of(
            new PublicActionView(2, 15, alice, "klutz_choice", PublicActionKind.PLAYER_ACTION, AbilityTargetData.player(bob)),
            new PublicActionView(1, 20, alice, "klutz_choice", PublicActionKind.PLAYER_ACTION, AbilityTargetData.player(alice)));
        var view = view(MatchPhase.FREE_DAY, MeetingState.DISCUSSION, actions);
        var presenter = new ObserverEventPresenter();
        var lines = presenter.render(view, "en_us", 1);
        assertEquals(4, lines.size());
        assertEquals(1, ((TranslatableContents) lines.get(0).getContents()).getArgs()[0]);
        assertEquals(2, ((TranslatableContents) lines.get(2).getContents()).getArgs()[0]);
        assertSame(lines, presenter.render(view, "en_us", 1));
    }
}
