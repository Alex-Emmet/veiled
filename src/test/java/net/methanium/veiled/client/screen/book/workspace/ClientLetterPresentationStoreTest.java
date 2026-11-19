package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.LetterTranslations;
import net.methanium.veiled.client.screen.LetterTestViews;
import net.methanium.veiled.client.screen.letters.model.LetterAction;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.screen.letters.model.LetterParagraph;
import net.methanium.veiled.client.screen.letters.model.LetterSpan;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

class ClientLetterPresentationStoreTest {
    @Test
    void newLettersStartOpenAndAboveExistingLetters() {
        var store = new ClientLetterPresentationStore();
        store.setMatch(UUID.randomUUID());
        var role = new LetterModel("role", LetterKind.ROLE, List.of());
        var information = new LetterModel("information", LetterKind.ROLE_INFORMATION, List.of());
        assertEquals(List.of("role"), store.reconcile(List.of(role)));
        assertFalse(store.state("role").closed);
        assertEquals(List.of("information"), store.reconcile(List.of(role, information)));
        assertFalse(store.state("information").closed);
        assertEquals(List.of("role", "information"), store.openOrder());
        assertTrue(store.state("information").unread);
    }

    @Test
    void openOrderSurvivesReconstructionClosingAndReopeningAndResetsWithMatch() {
        var store = new ClientLetterPresentationStore();
        store.setMatch(UUID.randomUUID());
        var role = new LetterModel("role", LetterKind.ROLE, List.of());
        var roster = new LetterModel("roster", LetterKind.ROSTER, List.of());
        var info = new LetterModel("info", LetterKind.INITIAL_INFORMATION, List.of());
        var models = List.of(role, roster, info);
        store.reconcile(models);
        store.state("info").open();
        var original = new LetterStack(store);
        original.reconcile(models);
        original.bringToFront("role");
        var rebuilt = new LetterStack(store);
        rebuilt.reconcile(models);
        assertEquals(List.of("roster", "info", "role"), rebuilt.selectionOrder());
        store.state("role").close();
        rebuilt.reconcile(List.of(roster, info));
        assertEquals(List.of("roster", "info"), store.openOrder());
        store.state("role").open();
        rebuilt.reconcile(models);
        assertEquals(List.of("roster", "info", "role"), rebuilt.selectionOrder());
        store.setMatch(UUID.randomUUID());
        assertTrue(store.openOrder().isEmpty());
        store.reconcileOpenOrder(List.of("role"));
        store.clear();
        assertTrue(store.openOrder().isEmpty());
    }

    @Test
    void independentlyRebuiltEquivalentLettersDoNotBecomeUnread() throws Exception {
        try (var ignored = new LetterTranslations("en_us")) {
            var reference = LetterTestViews.reference();
            var game = LetterTestViews.game(reference, List.of());
            var store = new ClientLetterPresentationStore();
            store.reconcile(LetterModelFactory.build(reference, game));
            store.state("roster").markRead();
            store.state("roster").open();
            store.state("roster").close();
            store.reconcile(LetterModelFactory.build(LetterTestViews.reference(), game));
            assertFalse(store.state("roster").unread);
        }
    }

    @Test
    void rebuildingPreservesClosedPinnedUnreadAndScrollState() {
        var store = new ClientLetterPresentationStore();
        var match = UUID.randomUUID();
        store.setMatch(match);
        var roster = new LetterModel("roster", LetterKind.ROSTER, List.of());
        var report = new LetterModel("report", LetterKind.ROLE_INFORMATION, List.of());
        store.reconcile(List.of(roster, report));
        assertFalse(store.state("roster").closed);
        assertFalse(store.state("report").closed);
        assertTrue(store.state("report").unread);
        var state = store.state("roster");
        state.scrollLine = 12;
        state.close();
        state.togglePin();
        store.setMatch(match);
        store.reconcile(List.of(roster, report));
        assertSame(state, store.state("roster"));
        assertTrue(state.closed);
        assertTrue(state.pinned);
        assertEquals(12, state.scrollLine);
        state.open();
        assertFalse(state.closed);
        assertFalse(state.pinned);
        assertTrue(state.unread);
        assertEquals(12, state.scrollLine);
    }

    @Test
    void contentChangesMarkLettersUnreadWithoutReopeningClosedLetters() {
        var store = new ClientLetterPresentationStore();
        var original = new LetterModel("report", LetterKind.ROLE_INFORMATION,
            List.of(new LetterParagraph(List.of(LetterSpan.text(Component.literal("Report"))))));
        store.reconcile(List.of(original));
        var state = store.state("report");
        state.open();
        state.close();
        store.reconcile(List.of(original));
        state.markRead();
        assertFalse(state.unread);
        var changed = new LetterModel("report", LetterKind.ROLE_INFORMATION,
            List.of(new LetterParagraph(List.of(new LetterSpan(Component.literal("Report").withStyle(
                net.minecraft.ChatFormatting.UNDERLINE), new LetterAction.OpenRole("chef"))))));
        store.reconcile(List.of(changed));
        assertTrue(state.unread);
        assertTrue(state.closed);
        state.open();
        state.markRead();
        store.reconcile(List.of(original));
        assertTrue(state.unread);
    }

    @Test
    void removedLettersNewMatchesAndDisconnectDiscardState() {
        var store = new ClientLetterPresentationStore();
        var roster = new LetterModel("roster", LetterKind.ROSTER, List.of());
        store.setMatch(UUID.randomUUID());
        store.reconcile(List.of(roster));
        var previous = store.state("roster");
        previous.close();
        store.setMatch(UUID.randomUUID());
        store.reconcile(List.of(roster));
        assertNotSame(previous, store.state("roster"));
        assertFalse(store.state("roster").closed);
        store.reconcile(List.of());
        assertThrows(IllegalArgumentException.class, () -> store.state("roster"));
        store.reconcile(List.of(roster));
        store.clear();
        assertThrows(IllegalArgumentException.class, () -> store.state("roster"));
    }
}
