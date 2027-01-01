package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.action.NightAdmissionTestAccess;

import static net.methanium.veiled.client.screen.inventory.ActionTestAccess.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.session.state.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;
import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;

final class DiagramInteractionControllerTest {
    @Test void cartographerReselectionPreservesClockwiseEndpointOrderThroughSubmission() {
        var sink = new RecordingActionSink();
        var controller = new DiagramInteractionController(sink);
        controller.activate(new AbilityView(UUID.randomUUID(), "cartographer_info", "name", "description", "cartographer", 1,
            TargetSpec.exactlyPlayers(2, true, false), null, ChoiceRequirement.OPTIONAL, NightDecisionState.UNRESOLVED,
            false, true, true));
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        controller.clickPlayer(first);
        controller.clickPlayer(second);
        controller.clickPlayer(first);
        controller.clickPlayer(first);
        assertEquals(java.util.List.of(second, first), controller.snapshot().orderedPlayers());
        controller.submitDraft();
        assertEquals(new AbilityTarget.PlayerListTarget(java.util.List.of(second, first)), sink.target);
        assertEquals(java.util.List.of(second, first), controller.snapshot().orderedPlayers());
    }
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
            var model = net.methanium.veiled.client.screen.inventory.ActionTestAccess.instruction(net.minecraft.network.chat.Component.literal("Action"), interaction);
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
        assertFalse(controller.rolePickerOpen());
        assertEquals(0, controller.selectedCount());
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
    @Test
    void controllerClearWithdrawsAuthoritativeSelectionBeforeLock() {
        var session = net.methanium.veiled.game.fixtures.TestSessionFactory.createNightSelection(2);
        var actor = session.players().getFirst();
        var target = session.players().get(1);
        var ability = session.newAbilityInstance(actor, net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry.get("assassin_kill"));
        PlayerTestAccess.addAbility(actor, ability);
        var controller = new DiagramInteractionController(new ClientActionSink() {
            private UUID internal(UUID id) { return net.methanium.veiled.network.receiver.gameplay.ClientActionHandles.forSession(session).require(session, actor.id(), session.round(), id); }
            @Override public void selectAbility(UUID id, AbilityTarget selected) { session.actions().select(actor.id(), internal(id), selected); }
            @Override public void clearDecision(UUID id) { session.actions().clearNightDecision(actor.id(), internal(id)); }
            @Override public void passAbility(UUID id) { session.actions().passNightAbility(actor.id(), internal(id)); }
            @Override public void nominate(UUID player) {}
            @Override public void callEarlyEnd() {}
            @Override public void answerPrompt(UUID prompt, AbilityTarget selected) {}
            @Override public void skipPrompt(UUID prompt) {}
        });
        var views = new net.methanium.veiled.network.projection.gameplay.PlayerViewService();
        controller.activate(views.build(session, actor.id()).abilities().getFirst());
        controller.clickPlayer(target.id());
        controller.reconcile(views.build(session, actor.id()));
        assertTrue(controller.active());
        assertFalse(controller.pendingSubmission());
        controller.activate(views.build(session, actor.id()).abilities().getFirst());
        controller.cancel();
        assertEquals(new AbilityTarget.PlayerTarget(target.id()), session.actions().selectedTarget(actor.id(), ability.instanceId()));
        controller.activate(views.build(session, actor.id()).abilities().getFirst());
        controller.clear();
        controller.reconcile(views.build(session, actor.id()));
        assertFalse(controller.snapshot().selected(target.id()));
        session.actions().forceResolveNightDecisions();
        assertFalse(NightAdmissionTestAccess.lockAllAndSnapshot(session).containsKey(ability.instanceId()));
    }

    @Test
    void rejectedReplacementRestoresConfirmedSelectionInsteadOfDraft() {
        var controller = new DiagramInteractionController(new RecordingActionSink());
        controller.activate(abilityWithSelectedTarget(alice));
        UUID replacement = UUID.randomUUID();
        controller.clickPlayer(replacement);
        assertFalse(controller.snapshot().selected(alice));
        assertTrue(controller.snapshot().selected(replacement));
        controller.actionRejected("select_ability");
        assertTrue(controller.snapshot().selected(alice));
        assertFalse(controller.snapshot().selected(replacement));
    }

    @Test
    void rejectedClearRestoresConfirmedListAfterLocalRemoval() {
        var sink = new RecordingActionSink();
        var controller = new DiagramInteractionController(sink);
        var selected = net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData.from(
            new AbilityTarget.PlayerListTarget(java.util.List.of(alice)));
        controller.activate(new AbilityView(abilityId, "test", "name", "description", "test", 1,
            TargetSpec.exactlyPlayers(1, true, false), selected, ChoiceRequirement.OPTIONAL,
            NightDecisionState.SELECTED, false, true, true));
        controller.clickPlayer(alice);
        assertFalse(controller.snapshot().selected(alice));
        assertNull(sink.clearedDecision);
        controller.clear();
        controller.actionRejected("clear_ability_decision");
        assertTrue(controller.snapshot().selected(alice));
    }

    private static final UUID alice = UUID.randomUUID();

    @Test void primaryConfirmKeepsDraftAndNeverAutomaticallySubmits() {
        var sink = new RecordingActionSink();
        var controller = new DiagramInteractionController(sink);
        var ability = ability(TargetSpec.exactlyPlayers(3, true, false));
        var entry = new AbilityActionBarEntry(ability);
        assertEquals(ActionButtonOperation.USE, ActionButtonGroup.from(entry, controller, false).buttons().getFirst().operation());
        controller.useAbility(ability);
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        controller.clickPlayer(alice);
        controller.clickPlayer(b);
        controller.clickPlayer(c);
        assertNull(sink.target);
        var full = ActionButtonGroup.from(entry, controller, true).buttons().getFirst();
        assertEquals("veiled:ui/action_progress/3_3", full.progress().sprite().toString());
        assertTrue(full.enabled());
        controller.clickPlayer(c);
        var partial = ActionButtonGroup.from(entry, controller, true).buttons().getFirst();
        assertEquals("veiled:ui/action_progress/2_3", partial.progress().sprite().toString());
        assertFalse(partial.enabled());
        controller.useAbility(ability);
        assertEquals(2, controller.selectedCount());
        assertNull(sink.target);
        controller.clickPlayer(c);
        controller.useAbility(ability);
        assertEquals(new AbilityTarget.PlayerListTarget(java.util.List.of(alice, b, c)), sink.target);
        assertEquals(3, controller.selectedCount());
        var pending = ActionButtonGroup.from(entry, controller, true).buttons().getFirst();
        assertEquals(ActionButtonOperation.CONFIRM, pending.operation());
        assertFalse(pending.enabled());
    }

    @Test void poChargeUsesSameInstanceAndCannotBeSubmittedThroughConfirm() {
        var sink = new RecordingActionSink();
        var controller = new DiagramInteractionController(sink);
        var po = new AbilityView(abilityId, "po_kill", "name", "description", "kill", 1,
            new TargetSpec(TargetInputKind.PLAYER_LIST, 0, 1, true, false), null,
            ChoiceRequirement.REQUIRED, NightDecisionState.UNRESOLVED, false, true, true);
        controller.useAbility(po);
        controller.useAbility(po);
        assertFalse(controller.canSubmit());
        assertNull(sink.target);
        var group = ActionButtonGroup.from(new AbilityActionBarEntry(po), controller, true);
        assertEquals(ActionButtonOperation.CHARGE, group.buttons().get(1).operation());
        controller.charge();
        assertEquals(abilityId, sink.ability);
        assertEquals(new AbilityTarget.PlayerListTarget(java.util.List.of()), sink.target);
        assertNull(sink.passedAbility);
        var charged = new AbilityView(abilityId, "po_kill", "name", "description", "kill", 1,
            TargetSpec.exactlyPlayers(3, true, false), null, ChoiceRequirement.REQUIRED,
            NightDecisionState.UNRESOLVED, false, true, true);
        controller.activate(charged);
        assertEquals(1, ActionButtonGroup.from(new AbilityActionBarEntry(charged), controller, true).buttons().size());
        controller.charge();
        assertFalse(controller.pendingSubmission());
    }

    @Test void rejectedListConfirmationRestoresAuthoritativeDecision() {
        var fixture = selectedList();
        var sink = fixture.sink();
        var controller = fixture.controller();
        var selected = fixture.ability().selectedTarget();
        var ability = fixture.ability();
        controller.useAbility(ability);
        controller.clickPlayer(alice);
        assertNull(sink.target);
        assertEquals(selected, ability.selectedTarget());
        UUID replacement = UUID.randomUUID();
        controller.clickPlayer(replacement);
        controller.useAbility(ability);
        controller.actionRejected("select_ability");
        assertTrue(controller.snapshot().selected(alice));
        assertFalse(controller.snapshot().selected(replacement));
        assertFalse(controller.pendingSubmission());
        assertTrue(controller.canSubmit());
    }

    @Test void recordedProgressPassAndLockRemainAuthoritative() {
        var controller = new DiagramInteractionController(new RecordingActionSink());
        var passed = passedAbility();
        var group = ActionButtonGroup.from(new AbilityActionBarEntry(passed), controller, false);
        assertNull(group.buttons().getFirst().progress());
        assertEquals(ActionButtonOperation.PASS, group.buttons().get(1).operation());
        var locked = new AbilityView(abilityId, passed.id(), passed.name(), passed.description(), passed.presentationId(), 1,
            passed.targetSpec(), null, ChoiceRequirement.OPTIONAL, NightDecisionState.PASSED, true, true, true);
        assertTrue(ActionButtonGroup.from(new AbilityActionBarEntry(locked), controller, false).buttons().stream()
            .noneMatch(ActionButtonSpec::enabled));
        var selected = abilityWithSelectedTarget(alice);
        var primary = ActionButtonGroup.from(new AbilityActionBarEntry(selected), controller, false).buttons().getFirst();
        assertEquals("veiled:ui/action_progress/1_1", primary.progress().sprite().toString());
        assertNull(new TargetProgress(4, 5).sprite());
    }

    @Test void skipDiscardsDraftWithoutSelectingOrClearingAndRejectionRestoresConfirmedTargets() {
        var fixture = selectedList();
        var sink = fixture.sink();
        var controller = fixture.controller();
        var selected = fixture.ability().selectedTarget();
        var ability = fixture.ability();
        controller.activate(ability);
        controller.clickPlayer(alice);
        controller.clickPlayer(UUID.randomUUID());
        controller.pass();
        assertEquals(abilityId, sink.passedAbility);
        assertEquals(0, controller.selectedCount());
        assertNull(sink.target);
        assertNull(sink.clearedDecision);
        controller.actionRejected("pass_ability");
        assertTrue(controller.snapshot().selected(alice));
        controller.activate(new AbilityView(abilityId, "test", "name", "description", "test", 1,
            TargetSpec.none(), null, ChoiceRequirement.OPTIONAL, NightDecisionState.UNRESOLVED,
            false, true, true), false);
        controller.pass();
        assertNull(sink.target);
    }

    private record SelectedListFixture(RecordingActionSink sink, DiagramInteractionController controller, AbilityView ability) {}

    private static SelectedListFixture selectedList() {
        var sink = new RecordingActionSink();
        var controller = new DiagramInteractionController(sink);
        var selected = net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData.from(
            new AbilityTarget.PlayerListTarget(java.util.List.of(alice)));
        var ability = new AbilityView(abilityId, "test", "name", "description", "test", 1,
            TargetSpec.exactlyPlayers(1, true, false), selected, ChoiceRequirement.OPTIONAL,
            NightDecisionState.SELECTED, false, true, true);
        return new SelectedListFixture(sink, controller, ability);
    }

    private static AbilityView abilityWithSelectedTarget(UUID target) {
        return new AbilityView(abilityId, "test", "name", "description", "test", 1,
            TargetSpec.player(true, false), net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData.player(alice),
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

    private static net.methanium.veiled.network.view.gameplay.PlayerGameView view(AbilityView ability) {
        return new net.methanium.veiled.network.view.gameplay.PlayerGameView(UUID.randomUUID(), UUID.randomUUID(),
            net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION, 1, 0L,
            new net.methanium.veiled.network.view.gameplay.publicview.RolePublicView("test", "test", "test", "test", "test",
                "GOOD", "VILLAGER", 0, 0, 0), java.util.List.of(), true, false, 0,
            java.util.List.of(ability), java.util.List.of(), java.util.List.of(), java.util.List.of(),
            java.util.List.of(), java.util.List.of(), null, null,
            new net.methanium.veiled.network.view.gameplay.participant.NominationView(false, 3,
                TargetSpec.publicPlayer(true, true), java.util.List.of()),
            new net.methanium.veiled.network.view.gameplay.publicview.TableLayoutView(0, 0),
            new net.methanium.veiled.network.view.gameplay.publicview.MeetingPublicView(
                net.methanium.veiled.game.mechanics.meeting.MeetingState.DISCUSSION, null, java.util.List.of(), 0, 0), null, null);
    }

    private static final class RecordingActionSink implements ClientActionSink {
        private UUID ability;
        private AbilityTarget target;
        private UUID clearedDecision;
        private UUID passedAbility;
        @Override public void selectAbility(UUID id, AbilityTarget selected) { ability = id; target = selected; }
        @Override public void clearDecision(UUID id) { clearedDecision = id; }
        @Override public void passAbility(UUID id) { passedAbility = id; }
        @Override public void nominate(UUID player) {}
        @Override public void callEarlyEnd() {}
        @Override public void answerPrompt(UUID prompt, AbilityTarget target) {}
        @Override public void skipPrompt(UUID prompt) {}
    }
}
