package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.ability.TargetInputKind;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.action.NightDecisionState;
import net.methanium.veiled.network.view.AbilityView;
import net.methanium.veiled.game.presentation.ActionPresentationRegistry;

final class DiagramInteractionControllerTest {
    @Test void instructionTextCoversEveryInputAndPendingSubmission() {
        var expected = java.util.Map.of(
            TargetInputKind.PLAYER, "gui.veiled.action.click_submit",
            TargetInputKind.PLAYER_LIST, "gui.veiled.select_player",
            TargetInputKind.PLAYER_DIRECTION, "gui.veiled.select_player",
            TargetInputKind.PLAYER_ROLE_GUESS, "gui.veiled.select_player",
            TargetInputKind.GUESS_LIST, "gui.veiled.select_player",
            TargetInputKind.ROLE, "gui.veiled.select_role",
            TargetInputKind.NONE, "gui.veiled.submitting",
            TargetInputKind.TEXT, "gui.veiled.action.text_input");
        for (var kind : TargetInputKind.values()) {
            var interaction = new DiagramInteractionController(new RecordingActionSink());
            interaction.activate(ability(new TargetSpec(kind, 0, 2, true, true)));
            var model = ActionInstructionText.from(net.minecraft.network.chat.Component.literal("Action"), interaction);
            assertEquals(expected.get(kind), ((net.minecraft.network.chat.contents.TranslatableContents) model.instruction().getContents()).getKey());
            if (kind == TargetInputKind.PLAYER_LIST || kind == TargetInputKind.GUESS_LIST)
                assertEquals("gui.veiled.selection_range", ((net.minecraft.network.chat.contents.TranslatableContents) model.progress().getContents()).getKey());
        }
    }

    @Test
    void interactionCarriesPresentationInsteadOfAbilityId() {
        DiagramInteractionController controller = new DiagramInteractionController(new RecordingActionSink());
        controller.activate(new AbilityView(UUID.randomUUID(), "imp_kill", "name", "description", "kill", 1,
            TargetSpec.player(true, true), null, ChoiceRequirement.REQUIRED, NightDecisionState.UNRESOLVED,
            false, true, true));
        assertEquals("kill", controller.snapshot().presentationId());
    }

    @Test
    void nominationInteractionUsesNominationCandidatePresentation() {
        DiagramInteractionController controller = new DiagramInteractionController(new RecordingActionSink());
        controller.activateNomination(TargetSpec.publicPlayer(true, true));
        assertEquals(ActionPresentationRegistry.NOMINATION_CANDIDATE, controller.snapshot().presentationId());
    }

    @Test
    void playerTargetSubmitsSelectedPlayerAndWaitsForAcknowledgement() {
        RecordingActionSink sink = new RecordingActionSink();
        DiagramInteractionController controller = new DiagramInteractionController(sink);
        UUID abilityId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        controller.activate(new AbilityView(abilityId, "imp_kill", "name", "description", "kill", 1,
            TargetSpec.player(true, true), null, ChoiceRequirement.REQUIRED, NightDecisionState.UNRESOLVED,
            false, true, true));
        controller.clickPlayer(targetId);
        assertEquals(abilityId, sink.ability);
        assertEquals(new AbilityTarget.PlayerTarget(targetId), sink.target);
        assertTrue(controller.pendingSubmission());
        assertTrue(controller.snapshot().selected(targetId));
    }

    @Test
    void playerListTogglesAndStopsAtMaximum() {
        DiagramInteractionController controller = new DiagramInteractionController(new RecordingActionSink());
        controller.activate(ability(TargetSpec.exactlyPlayers(2, true, false)));
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        controller.clickPlayer(a);
        controller.clickPlayer(b);
        controller.clickPlayer(UUID.randomUUID());
        assertEquals(2, controller.selectedCount());
        controller.clickPlayer(a);
        assertEquals(1, controller.selectedCount());
    }

    @Test
    void guessListHonorsMaximumAndAllowsReplacingExistingGuess() {
        DiagramInteractionController controller = new DiagramInteractionController(new RecordingActionSink());
        controller.activate(ability(new TargetSpec(TargetInputKind.GUESS_LIST, 0, 1, false, false)));
        UUID player = UUID.randomUUID();
        controller.clickPlayer(player);
        controller.chooseRole("monk");
        controller.clickPlayer(UUID.randomUUID());
        assertFalse(controller.rolePickerOpen());
        assertEquals(1, controller.selectedCount());
        controller.clickPlayer(player);
        assertTrue(controller.rolePickerOpen());
        controller.chooseRole("imp");
        assertEquals(1, controller.selectedCount());
        assertEquals("imp", controller.guessedRole(player));
    }

    @Test
    void cancellingExistingTargetDoesNotClearIt() {
        RecordingActionSink sink = new RecordingActionSink();
        DiagramInteractionController controller = new DiagramInteractionController(sink);
        controller.activate(abilityWithSelectedTarget(alice));

        controller.cancel();

        assertNull(sink.clearedDecision);
    }

    @Test
    void cancellingExistingPassDoesNotClearIt() {
        RecordingActionSink sink = new RecordingActionSink();
        DiagramInteractionController controller = new DiagramInteractionController(sink);
        controller.activate(passedAbility());

        controller.cancel();

        assertNull(sink.clearedDecision);
    }

    @Test
    void clearExplicitlyRemovesExistingDecision() {
        RecordingActionSink sink = new RecordingActionSink();
        DiagramInteractionController controller = new DiagramInteractionController(sink);
        controller.activate(abilityWithSelectedTarget(alice));

        controller.clear();

        assertEquals(abilityId, sink.clearedDecision);
    }

    @Test
    void rejectedPassKeepsInteractionOpen() {
        DiagramInteractionController controller = new DiagramInteractionController(new RecordingActionSink());
        controller.activate(ability(ChoiceRequirement.OPTIONAL, NightDecisionState.UNRESOLVED));
        controller.pass();
        controller.actionRejected("pass_ability");
        assertTrue(controller.active());
        assertFalse(controller.pendingSubmission());
    }

    @Test
    void rejectedClearKeepsExistingSelectionVisible() {
        DiagramInteractionController controller = new DiagramInteractionController(new RecordingActionSink());
        controller.activate(abilityWithSelectedTarget(alice));
        controller.clear();
        controller.actionRejected("clear_ability_decision");
        assertTrue(controller.snapshot().selected(alice));
        assertFalse(controller.pendingSubmission());
    }

    @Test
    void acceptedPassClosesInteractionOnReconcile() {
        DiagramInteractionController controller = new DiagramInteractionController(new RecordingActionSink());
        AbilityView initial = ability(ChoiceRequirement.OPTIONAL, NightDecisionState.UNRESOLVED);
        controller.activate(initial);
        controller.pass();
        controller.reconcile(view(passed(initial.instanceId())));
        assertFalse(controller.active());
    }

    @Test
    void acceptedClearRemovesOldSelectionOnReconcile() {
        DiagramInteractionController controller = new DiagramInteractionController(new RecordingActionSink());
        AbilityView initial = abilityWithSelectedTarget(alice);
        controller.activate(initial);
        controller.clear();
        controller.reconcile(view(new AbilityView(abilityId, "test", "name", "description", "test", 1,
            TargetSpec.player(true, false), null, ChoiceRequirement.REQUIRED, NightDecisionState.UNRESOLVED,
            false, true, true)));
        assertFalse(controller.snapshot().selected(alice));
        assertFalse(controller.pendingSubmission());
    }

    private static final UUID abilityId = UUID.randomUUID();
    private static final UUID alice = UUID.randomUUID();

    private static AbilityView abilityWithSelectedTarget(UUID target) {
        return new AbilityView(abilityId, "test", "name", "description", "test", 1,
            TargetSpec.player(true, false), net.methanium.veiled.network.view.AbilityTargetData.player(alice),
            ChoiceRequirement.REQUIRED, NightDecisionState.SELECTED, false, true, true);
    }

    private static AbilityView passedAbility() {
        return new AbilityView(abilityId, "test", "name", "description", "test", 1,
            TargetSpec.player(true, false), null,
            ChoiceRequirement.OPTIONAL, NightDecisionState.PASSED, false, true, true);
    }

    private static AbilityView ability(TargetSpec spec) {
        return new AbilityView(UUID.randomUUID(), "test", "name", "description", "test", 1, spec, null,
            ChoiceRequirement.REQUIRED, NightDecisionState.UNRESOLVED, false, true, true);
    }

    private static AbilityView ability(ChoiceRequirement choice, NightDecisionState state) {
        return new AbilityView(abilityId, "test", "name", "description", "test", 1,
            TargetSpec.player(true, false), null, choice, state, false, true, true);
    }

    private static AbilityView passed(UUID id) {
        return new AbilityView(id, "test", "name", "description", "test", 1,
            TargetSpec.player(true, false), null, ChoiceRequirement.OPTIONAL, NightDecisionState.PASSED,
            false, true, true);
    }

    private static net.methanium.veiled.network.view.PlayerGameView view(AbilityView ability) {
        return new net.methanium.veiled.network.view.PlayerGameView(UUID.randomUUID(), UUID.randomUUID(),
            net.methanium.veiled.game.MatchPhase.NIGHT_SELECTION, 1, 0L,
            new net.methanium.veiled.network.view.RolePublicView("test", "test", "test", "test", "test",
                "GOOD", "VILLAGER", 0, 0, 0), java.util.List.of(), true, false, 0,
            java.util.List.of(ability), java.util.List.of(), java.util.List.of(), java.util.List.of(),
            java.util.List.of(), java.util.List.of(), null, null,
            new net.methanium.veiled.network.view.NominationView(false, 3,
                TargetSpec.publicPlayer(true, true), java.util.List.of()),
            new net.methanium.veiled.network.view.TableLayoutView(0, 0),
            new net.methanium.veiled.network.view.MeetingPublicView(
                net.methanium.veiled.game.meeting.MeetingState.DISCUSSION, null, java.util.List.of(), 0, 0), null, null);
    }

    private static final class RecordingActionSink implements ClientActionSink {
        private UUID ability;
        private AbilityTarget target;
        private UUID clearedDecision;
        @Override public void selectAbility(UUID id, AbilityTarget selected) { ability = id; target = selected; }
        @Override public void clearDecision(UUID id) { clearedDecision = id; }
        @Override public void passAbility(UUID id) {}
        @Override public void nominate(UUID player) {}
        @Override public void callEarlyEnd() {}
        @Override public void answerPrompt(UUID prompt, AbilityTarget target) {}
        @Override public void skipPrompt(UUID prompt) {}
    }
}
