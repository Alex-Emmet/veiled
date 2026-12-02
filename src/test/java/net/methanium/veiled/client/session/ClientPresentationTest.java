package net.methanium.veiled.client.session;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import org.junit.jupiter.api.Test;

class ClientPresentationTest {
    private final UUID match = UUID.randomUUID();
    private final UUID viewer = UUID.randomUUID();

    @Test
    void clockSamplesDoNotInvalidateLettersOrInteractions() {
        assertEquals(Set.of(UiDomain.CLOCK), ClientPresentation.changes(view(100, List.of()), view(99, List.of()), false));
    }

    @Test
    void meetingCountdownDoesNotInvalidateDiagramOrActions() {
        var before = new MeetingPublicView(null, null, List.of(), 100, 200);
        var after = new MeetingPublicView(null, null, List.of(), 99, 200);
        assertEquals(Set.of(UiDomain.CLOCK), ClientPresentation.changes(view(100, List.of(), before), view(100, List.of(), after), false));
    }

    @Test
    void identicalContentDoesNotInvalidatePresentation() {
        assertTrue(ClientPresentation.changes(view(100, List.of()), view(100, List.of()), false).isEmpty());
    }

    @Test
    void changedActionHandleRefreshesBindingsWithoutInvalidatingLetterText() {
        var changes = ClientPresentation.changes(view(100, List.of(ability())), view(100, List.of(ability())), false);
        assertEquals(Set.of(UiDomain.ACTIONS, UiDomain.DIAGRAM), changes);
    }

    @Test
    void semanticLetterChangeDoesNotInvalidateOtherDomains() {
        assertEquals(Set.of(UiDomain.LETTERS), ClientPresentation.changes(view(100, List.of()), view(100, List.of()), true));
    }

    private AbilityView ability() {
        return new AbilityView(UUID.randomUUID(), "action", "name", "description", "presentation", 1,
            TargetSpec.none(), null, null, null, false, true, true);
    }

    private PlayerGameView view(long ticks, List<AbilityView> abilities) {
        return view(ticks, abilities, null);
    }

    private PlayerGameView view(long ticks, List<AbilityView> abilities, MeetingPublicView meeting) {
        return new PlayerGameView(match, viewer, MatchPhase.NIGHT_SELECTION, 1, ticks,
            new RolePublicView("chef", "Chef", "", "", "", "", "", 0, 0, 0), List.of(), true, false, 0,
            abilities, List.of(), List.of(), List.of(), List.of(), List.of(), new RosterConfigurationView(1, 0, 0, 0),
            null, null, null, null, meeting, null, null, null);
    }
}
