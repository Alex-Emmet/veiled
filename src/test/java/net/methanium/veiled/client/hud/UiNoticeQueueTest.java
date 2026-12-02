package net.methanium.veiled.client.hud;

import net.methanium.veiled.game.session.state.*;

import static org.junit.jupiter.api.Assertions.*;
import net.methanium.veiled.network.notice.UiNoticePriority;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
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

class UiNoticeQueueTest {
    private static UiNotice<String> notice(String key, String group, UiNoticePriority priority, long ticks) {
        return new UiNotice<>(key, group, key, priority, ticks);
    }

    @Test void roleAssignmentPreemptsPhaseAndSurvivesRequiredChoiceAndCapacity() {
        var queue = new UiNoticeQueue<String>(0);
        queue.offer(notice("night", "phase", UiNoticePriority.PHASE, 20));
        queue.offer(notice("role", "role_assignment", UiNoticePriority.ROLE_ASSIGNMENT, 120));
        assertEquals("role", queue.current());
        queue.tick();
        queue.offer(notice("choice", "decision", UiNoticePriority.REQUIRED_CHOICE, 200));
        for (int i = 0; i < 200; i++) queue.tick();
        assertEquals("role", queue.current());
        for (int i = 0; i < 118; i++) queue.tick();
        assertEquals("role", queue.current());
        queue.tick();
        assertNull(queue.current());
    }

    @Test void pendingOrdinaryNoticesExpireWithoutDuplicateRefresh() {
        var queue = new UiNoticeQueue<String>();
        queue.offer(notice("choice", "decision", UiNoticePriority.REQUIRED_CHOICE, 200));
        queue.offer(notice("hint", "information", UiNoticePriority.INFORMATION, 20));
        queue.offer(notice("phase", "phase", UiNoticePriority.PHASE, 20));
        queue.offer(notice("nomination", "nomination", UiNoticePriority.NOMINATION, 20));
        for (int i = 0; i < 79; i++) queue.tick();
        assertEquals(3, queue.pendingCount());
        queue.tick();
        assertEquals(1, queue.pendingCount());
        queue.offer(notice("hint", "information", UiNoticePriority.INFORMATION, 40));
        for (int i = 0; i < 39; i++) queue.tick();
        assertEquals(1, queue.pendingCount());
        queue.tick();
        assertEquals(0, queue.pendingCount());
        assertEquals("choice", queue.current());
    }

    @Test void activeInformationKeepsItsDurationAndProtectedPendingEventsDoNotAgeOut() {
        var queue = new UiNoticeQueue<String>();
        queue.offer(notice("hint", "information", UiNoticePriority.INFORMATION, 200));
        for (int i = 0; i < 150; i++) queue.tick();
        assertEquals("hint", queue.current());
        queue.offer(notice("error", "error", UiNoticePriority.ERROR, 200));
        for (var priority : List.of(UiNoticePriority.ROLE_ASSIGNMENT, UiNoticePriority.PUBLIC_DECLARATION,
                UiNoticePriority.LIFE_EVENT, UiNoticePriority.REQUIRED_CHOICE)) {
            queue.offer(notice(priority.name(), "protected", priority, 20));
        }
        for (int i = 0; i < 150; i++) queue.tick();
        assertEquals(4, queue.pendingCount());
        queue.invalidateGroup("error");
        assertEquals(UiNoticePriority.REQUIRED_CHOICE.name(), queue.current());
    }

    @Test void lifeEventPreemptsAndResumesPhaseWithRemainingTime() {
        var queue = new UiNoticeQueue<String>();
        queue.offer(notice("night", "phase", UiNoticePriority.PHASE, 40));
        queue.tick();
        queue.offer(notice("death", "life", UiNoticePriority.LIFE_EVENT, 60));
        queue.offer(notice("hint", "hint", UiNoticePriority.INFORMATION, 5));
        assertEquals("death", queue.current());
        for (int i = 0; i < 60; i++) queue.tick();
        assertEquals("night", queue.current());
        for (int i = 0; i < 39; i++) queue.tick();
        assertEquals("hint", queue.current());
    }

    @Test void obsoletePhaseAndResolvedDecisionNeverResume() {
        var queue = new UiNoticeQueue<String>();
        queue.offer(notice("return-home", "phase", UiNoticePriority.PHASE, 40));
        queue.offer(notice("death", "life", UiNoticePriority.LIFE_EVENT, 2));
        queue.offer(notice("choice", "decision", UiNoticePriority.REQUIRED_CHOICE, 40));
        queue.invalidateGroup("phase");
        queue.invalidateGroup("decision");
        queue.offer(notice("night", "phase", UiNoticePriority.PHASE, 40));
        queue.tick(); queue.tick();
        assertEquals("night", queue.current());
        assertEquals(0, queue.pendingCount());
    }

    @Test void equalPriorityIsFifoAndDuplicateKeysCoalesce() {
        var queue = new UiNoticeQueue<String>();
        queue.offer(notice("first", "life", UiNoticePriority.LIFE_EVENT, 1));
        queue.offer(notice("second", "life", UiNoticePriority.LIFE_EVENT, 1));
        queue.offer(notice("second", "life", UiNoticePriority.LIFE_EVENT, 1));
        queue.offer(notice("third", "life", UiNoticePriority.LIFE_EVENT, 1));
        assertEquals(2, queue.pendingCount());
        queue.tick(); assertEquals("second", queue.current());
        queue.tick(); assertEquals("third", queue.current());
        queue.tick(); assertNull(queue.current());
    }

    @Test void overflowEvictsInformationAndProtectsCriticalEvents() {
        var queue = new UiNoticeQueue<String>(2);
        queue.offer(notice("error", "error", UiNoticePriority.ERROR, 1));
        for (int i = 0; i < 10; i++) queue.offer(notice("hint" + i, "hint", UiNoticePriority.INFORMATION, 1));
        assertEquals(2, queue.pendingCount());
        for (int i = 0; i < 5; i++) queue.offer(notice("death" + i, "life", UiNoticePriority.LIFE_EVENT, 1));
        assertEquals(5, queue.pendingCount());
        for (int i = 0; i < 5; i++) { queue.tick(); assertEquals("death" + i, queue.current()); }
        queue.clear();
        assertNull(queue.current());
        assertEquals(0, queue.pendingCount());
    }

    @Test void invalidatingActiveNoticeImmediatelyAdvances() {
        var queue = new UiNoticeQueue<String>();
        queue.offer(notice("choice", "decision", UiNoticePriority.REQUIRED_CHOICE, 20));
        queue.offer(notice("phase", "phase", UiNoticePriority.PHASE, 20));
        queue.invalidateGroup("decision");
        assertEquals("phase", queue.current());
        assertThrows(IllegalArgumentException.class, () -> notice("bad", "hint", UiNoticePriority.INFORMATION, 0));
    }

    @Test void declarationIsProtectedAndRetainsTimeAfterRequiredChoiceInterrupts() {
        var queue = new UiNoticeQueue<String>(0);
        queue.offer(notice("information", "information", UiNoticePriority.INFORMATION, 20));
        queue.offer(notice("heretic", "declaration", UiNoticePriority.PUBLIC_DECLARATION, 160));
        for (int i = 0; i < 30; i++) queue.tick();
        queue.offer(notice("choice", "decision", UiNoticePriority.REQUIRED_CHOICE, 2));
        queue.tick(); queue.tick();
        assertEquals("heretic", queue.current());
        for (int i = 0; i < 129; i++) queue.tick();
        assertEquals("heretic", queue.current());
        queue.tick();
        assertNull(queue.current());
    }

    @Test void popupAndSplashShareOneQueueAndDeathsDisplaySequentially() {
        ClientUiState.acceptMatch(UUID.randomUUID());
        ClientUiState.showPopup(Component.literal("information"), 1);
        ClientUiState.showSplashEvent("1", "life", Component.literal("personal death"), Component.empty(),
            2, UiNoticePriority.LIFE_EVENT, MatchPhase.MORNING);
        ClientUiState.showSplashEvent("2", "life", Component.literal("public death"), Component.empty(),
            2, UiNoticePriority.LIFE_EVENT, MatchPhase.MORNING);
        assertNull(ClientUiState.popupText());
        assertEquals("personal death", ClientUiState.splashTitle().getString());
        ClientUiState.tickNotices(); ClientUiState.tickNotices();
        assertEquals("public death", ClientUiState.splashTitle().getString());
        ClientUiState.tickNotices(); ClientUiState.tickNotices();
        assertEquals("information", ClientUiState.popupText().getString());
        assertNull(ClientUiState.splashTitle());
    }

    @Test void obsoleteSplashAndEndPacketsCannotReplaceCurrentMatchNotices() {
        UUID previous = UUID.randomUUID(), current = UUID.randomUUID();
        ClientUiState.acceptMatch(previous);
        ClientUiState.acceptMatch(current);
        ClientUiState.receiveSplash(splash(current, "current"));
        ClientUiState.receiveSplash(splash(previous, "obsolete"));
        ClientUiState.receiveSplash(splash(UUID.randomUUID(), "unknown"));
        ClientUiState.acceptMatch(previous);
        ClientUiState.matchEnded(previous, null);
        assertEquals("current", ClientUiState.splashTitle().getString());
    }

    @Test void earlySplashesWaitForAuthoritativeMatchAndDiscardUnrelatedBuffers() {
        ClientUiState.endMatch(null);
        UUID accepted = UUID.randomUUID(), unrelated = UUID.randomUUID();
        ClientUiState.receiveSplash(splash(unrelated, "unrelated"));
        ClientUiState.receiveSplash(splash(accepted, "accepted"));
        assertNull(ClientUiState.currentNotice());
        ClientUiState.acceptMatch(accepted);
        assertEquals("accepted", ClientUiState.splashTitle().getString());
        ClientUiState.acceptMatch(unrelated);
        assertNull(ClientUiState.currentNotice());
    }

    private static net.methanium.veiled.network.payload.match.SplashPayload splash(UUID match, String title) {
        return new net.methanium.veiled.network.payload.match.SplashPayload(title, "", "", 20,
            UiNoticePriority.PUBLIC_DECLARATION, "declaration", title, match, MatchPhase.MEETING);
    }

    @Test void duplicateEventCannotRestartActivePendingOrCompletedNotice() {
        UUID match = UUID.randomUUID();
        ClientUiState.acceptMatch(match);
        ClientUiState.showSplashEvent("1", "declaration", Component.literal("heretic"), Component.empty(),
            2, UiNoticePriority.PUBLIC_DECLARATION, MatchPhase.MEETING);
        ClientUiState.tickNotices();
        ClientUiState.showSplashEvent("2", "life", Component.literal("death"), Component.empty(),
            2, UiNoticePriority.LIFE_EVENT, MatchPhase.MEETING);
        ClientUiState.showSplashEvent("1", "declaration", Component.literal("heretic"), Component.empty(),
            2, UiNoticePriority.PUBLIC_DECLARATION, MatchPhase.MEETING);
        ClientUiState.tickNotices(); ClientUiState.tickNotices();
        ClientUiState.showSplashEvent("1", "declaration", Component.literal("heretic"), Component.empty(),
            2, UiNoticePriority.PUBLIC_DECLARATION, MatchPhase.MEETING);
        ClientUiState.tickNotices();
        assertNull(ClientUiState.currentNotice());
        ClientUiState.showSplashEvent("1", "declaration", Component.literal("heretic"), Component.empty(),
            2, UiNoticePriority.PUBLIC_DECLARATION, MatchPhase.MEETING);
        assertNull(ClientUiState.currentNotice());
        ClientUiState.acceptMatch(UUID.randomUUID());
        ClientUiState.showSplashEvent("1", "declaration", Component.literal("new match"), Component.empty(),
            2, UiNoticePriority.PUBLIC_DECLARATION, MatchPhase.MEETING);
        assertEquals("new match", ClientUiState.splashTitle().getString());
    }

    @Test void phaseTransitionAndCanceledNominationDiscardOnlyObsoleteNotices() {
        UUID match = UUID.randomUUID();
        var previous = view(match, MatchPhase.MEETING, UUID.randomUUID());
        ClientUiState.onViewChanged(null, previous);
        ClientUiState.showSplashEvent("1", "phase", Component.literal("meeting"), Component.empty(),
            10, UiNoticePriority.PHASE, MatchPhase.MEETING);
        ClientUiState.showSplashEvent("2", "nomination", Component.literal("nominee"), Component.empty(),
            10, UiNoticePriority.NOMINATION, MatchPhase.MEETING);
        ClientUiState.showSplashEvent("3", "declaration", Component.literal("declaration"), Component.empty(),
            1, UiNoticePriority.PUBLIC_DECLARATION, MatchPhase.MEETING);
        ClientUiState.showSplashEvent("4", "life", Component.literal("death"), Component.empty(),
            1, UiNoticePriority.LIFE_EVENT, MatchPhase.MEETING);
        var canceled = view(match, MatchPhase.MEETING, null);
        ClientUiState.onViewChanged(previous, canceled);
        ClientUiState.onViewChanged(canceled, view(match, MatchPhase.RETURN_HOME, null));
        assertEquals("death", ClientUiState.splashTitle().getString());
        ClientUiState.tickNotices();
        assertEquals("declaration", ClientUiState.splashTitle().getString());
        ClientUiState.tickNotices();
        assertNull(ClientUiState.currentNotice());
    }

    @Test void cancelingActiveNominationImmediatelyRevealsNextNotice() {
        UUID match = UUID.randomUUID();
        var previous = view(match, MatchPhase.MEETING, UUID.randomUUID());
        ClientUiState.onViewChanged(null, previous);
        ClientUiState.showPopup(Component.literal("information"), 2);
        ClientUiState.showSplashEvent("1", "nomination", Component.literal("nominee"), Component.empty(),
            10, UiNoticePriority.NOMINATION, MatchPhase.MEETING);
        ClientUiState.onViewChanged(previous, view(match, MatchPhase.MEETING, null));
        assertEquals("information", ClientUiState.popupText().getString());
    }

    private static PlayerGameView view(UUID match, MatchPhase phase, UUID nominee) {
        return new PlayerGameView(match, match, phase, 1, 20, null, List.of(), true, false, 0,
            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, null, null, null,
            new MeetingPublicView(MeetingState.DISCUSSION, nominee, List.of(), 20, 0), null, null);
    }
}
