package net.methanium.veiled.client.onboarding;

import static net.methanium.veiled.client.onboarding.OnboardingExposure.*;
import static net.methanium.veiled.client.onboarding.OnboardingMatchContext.*;

import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.session.ClientNightInput;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.minecraft.client.Minecraft;

final class OnboardingTriggers {
    static final OnboardingProgress PROGRESS = new OnboardingProgress();

    private OnboardingTriggers() {}

    static java.util.List<String> candidates(PlayerGameView view, Minecraft client) {
        var result = new java.util.ArrayList<String>();
        String urgent = urgentCandidate(view);
        if (urgent != null) result.add(urgent);
        if (destination(view, net.methanium.veiled.map.model.position.PositionKind.MEETING_SEAT)
                && !PROGRESS.covered("meeting.arrive")) result.add("meeting.arrive");
        if (destination(view, net.methanium.veiled.map.model.position.PositionKind.HOUSE)
                && !PROGRESS.covered("night.return_home")) result.add("night.return_home");
        if (view.meeting() != null && view.selfId().equals(view.meeting().currentNominee())
                && !PROGRESS.covered("meeting.nominated")) result.add("meeting.nominated");
        if (meetingDiscussion(view) && view.nomination().available()
                && (client.gui.screen() == null || inventoryExposed()) && !PROGRESS.covered("meeting.nominate")) result.add("meeting.nominate");
        if (meetingDiscussion(view) && !view.alive() && !PROGRESS.covered("vote.dead")) result.add("vote.dead");
        if (meetingDiscussion(view) && !PROGRESS.covered("vote.basics")) result.add("vote.basics");
        if (executionBoardExposed() && !PROGRESS.covered("meeting.board")) result.add("meeting.board");
        if (voteModifierExposed() && (view.vote() == null || view.vote().lockedIntent() == null)
                && !PROGRESS.covered("vote.modified")) result.add("vote.modified");
        if (identityChanged && roleVisible && !PROGRESS.covered("role.changed")) result.add("role.changed");
        if (roleReadVisible && !roleLinkFollowed && exposed(LetterKind.ROLE) && !PROGRESS.covered("role.read")) result.add("role.read");
        if (roleDetailExposed() && !PROGRESS.covered("role.details")) result.add("role.details");
        if (roleVisible && view.ownRole() != null) {
            String team = switch (view.ownRole().team()) {
                case "GOOD" -> "team.good";
                case "BAD" -> "team.evil";
                case "NEUTRAL" -> "team.neutral";
                default -> null;
            };
            if (team != null && !PROGRESS.covered(team)) result.add(team);
        }
        if (specialGoalVisible(view) && !PROGRESS.covered("goal.special")) result.add("goal.special");
        if (teamLetterVisible && exposed(LetterKind.TEAM_DOSSIER) && !PROGRESS.covered("letter.team")) result.add("letter.team");
        if (rosterExposed() && !PROGRESS.covered("book.roster")) result.add("book.roster");
        if (referenceLinkExposed() && !PROGRESS.covered("role.read") && !PROGRESS.covered("book.links")) result.add("book.links");
        if (safeClaimsVisible && exposed(LetterKind.SAFE_CLAIMS) && !PROGRESS.covered("letter.safe_claims")) result.add("letter.safe_claims");
        if ((exposed(LetterKind.INITIAL_INFORMATION) || exposed(LetterKind.ROLE_INFORMATION))
                && !PROGRESS.covered("information.read")) result.add("information.read");
        if ((exposed(LetterKind.INITIAL_INFORMATION) || exposed(LetterKind.ROLE_INFORMATION))
                && !PROGRESS.covered("information.uncertainty")) result.add("information.uncertainty");
        if (neighborInformationExposed() && PROGRESS.covered("inventory.seats")
                && !PROGRESS.covered("information.neighbors")) result.add("information.neighbors");
        if (client.gui.screen() == null && !roleVisible && ClientBookReferenceState.viewForMatch(view.matchId()) != null
                && !PROGRESS.covered("book.open")) result.add("book.open");
        if (client.gui.screen() == null && isNight(view) && ClientNightInput.from(view).pending()
                && !PROGRESS.covered("inventory.open")) result.add("night.open_inventory");
        if (client.gui.screen() == null && workspaceExitPending && roleVisible
                && !(isNight(view) && ClientNightInput.from(view).pending()) && !PROGRESS.covered("inventory.open"))
            result.add("inventory.open");
        if (mapExposed() && !PROGRESS.covered("map.read")) result.add("map.read");
        if (chatExposed() && !PROGRESS.covered("chat.audience")) result.add("chat.audience");
        if (pickupExposed() && !PROGRESS.covered("item.pickup")) result.add("item.pickup");
        if (itemThrowExposed() && !PROGRESS.covered("item.throw")) result.add("item.throw");
        if (itemActionsExposed() && !PROGRESS.covered("item.actions")) result.add("item.actions");
        if (physicalDocumentExposed() && !PROGRESS.covered("document.read")) result.add("document.read");
        if (voiceReady() && !PROGRESS.covered("voice.setup")) result.add("voice.setup");
        if (notebookExposed() && !PROGRESS.covered("notebook.write")) result.add("notebook.write");
        if (shopExposed() && !PROGRESS.covered("shop.open")) result.add("shop.open");
        if (shopCancellationExposed() && !PROGRESS.covered("shop.cancel")) result.add("shop.cancel");
        if (inventoryExposed() && !PROGRESS.covered("inventory.seats")) result.add("inventory.seats");
        if (bookControlExposed() && !roleVisible && ClientBookReferenceState.viewForMatch(view.matchId()) != null
                && !PROGRESS.covered("book.open")) result.add("book.open");
        if (actionSurfaceExposed() && tickCount - actionExposureTick <= 2) {
            if (visibleAbilityControl && !PROGRESS.covered("ability.find") && view.abilities().stream().anyMatch(ability -> ability.manual() && ability.availableNow())) result.add("ability.find");
            if (visibleAbilityControl && view.phase() == MatchPhase.FREE_DAY && !PROGRESS.covered("ability.day")
                    && view.abilities().stream().anyMatch(ability -> ability.manual() && ability.availableNow())) result.add("ability.day");
            if (limitedAbilityExposed(view) && !PROGRESS.covered("ability.limited")) result.add("ability.limited");
            if (inventoryExposed() && visibleTargetTopic != null && visibleTargetHandle != null && !PROGRESS.covered(visibleTargetTopic)
                    && !retiredTargets.contains(new TargetOccurrence(visibleTargetHandle, view.round(), visibleTargetTopic))) result.add(visibleTargetTopic);
            for (String topic : new String[] { "target.ordered", "ability.agreement", "ability.immediate", "ability.skip", "ability.charge", "ability.selected" })
                if (visibleActionTopics.contains(topic) && !PROGRESS.covered(topic)) result.add(topic);
        }
        if (isNight(view) && !ClientNightInput.from(view).pending()) {
            String topic = nightCompleted ? "night.complete" : "night.none";
            if (!PROGRESS.covered(topic)) result.add(topic);
        }
        if (!view.alive() && !PROGRESS.covered("life.death")) result.add("life.death");
        if (revived && view.alive() && !PROGRESS.covered("life.revival")) result.add("life.revival");
        if ((view.phase() == MatchPhase.MORNING || view.phase() == MatchPhase.FREE_DAY)
                && !PROGRESS.covered("deduction.morning")) result.add("deduction.morning");
        return java.util.List.copyOf(result);
    }

    static boolean relevant(String topic, PlayerGameView view) {
        if (topic.equals("meeting.arrive")) return destination(view, net.methanium.veiled.map.model.position.PositionKind.MEETING_SEAT);
        if (topic.equals("night.return_home")) return destination(view, net.methanium.veiled.map.model.position.PositionKind.HOUSE);
        if (topic.equals("map.read")) return mapExposed();
        if (topic.equals("chat.audience")) return chatExposed();
        if (topic.equals("book.roster")) return rosterExposed();
        if (topic.equals("book.links")) return referenceLinkExposed();
        if (topic.equals("item.pickup")) return pickupExposed();
        if (topic.equals("item.throw")) return itemThrowExposed();
        if (topic.equals("item.actions")) return itemActionsExposed();
        if (topic.equals("document.read")) return physicalDocumentExposed() && (activeDocument == null
            || activeDocument.screen() == physicalDocument.screen() && activeDocument.id().equals(physicalDocument.id())
                && activeDocument.revision() == physicalDocument.revision());
        if (topic.equals("voice.setup")) return voiceReady();
        if (topic.equals("role.details")) return roleDetailExposed();
        if (topic.equals("inventory.open")) return workspaceExitPending && roleVisible && Minecraft.getInstance().gui.screen() == null;
        if (topic.equals("night.open_inventory")) return isNight(view) && ClientNightInput.from(view).pending() && Minecraft.getInstance().gui.screen() == null;
        if (topic.equals("notebook.write")) return notebookExposed();
        if (topic.equals("vote.turn")) return view.vote() != null && view.vote().yourTurn() && view.vote().ticksRemaining() > 0;
        if (topic.equals("meeting.early_end")) return view.earlyEndVote() != null && view.earlyEndVote().active();
        if (topic.equals("meeting.nominated")) return view.meeting() != null && view.selfId().equals(view.meeting().currentNominee());
        if (topic.equals("meeting.nominate")) return meetingDiscussion(view) && view.nomination().available()
            && (Minecraft.getInstance().gui.screen() == null || inventoryExposed());
        if (topic.equals("vote.dead")) return meetingDiscussion(view) && !view.alive();
        if (topic.equals("vote.basics")) return meetingDiscussion(view);
        if (topic.equals("meeting.board")) return executionBoardExposed() && view.meeting() != null
            && !view.meeting().boardOccupants().isEmpty();
        if (topic.equals("vote.modified")) return voteModifierExposed() && (view.vote() == null || view.vote().lockedIntent() == null);
        if (topic.equals("shop.open")) return shopExposed();
        if (topic.equals("shop.cancel")) return shopCancellationExposed();
        if (topic.equals("inventory.seats")) return inventoryExposed();
        if (topic.equals("ability.find")) return actionSurfaceExposed() && visibleAbilityControl && view.abilities().stream().anyMatch(ability -> ability.manual() && ability.availableNow());
        if (topic.equals("ability.day")) return actionSurfaceExposed() && visibleAbilityControl && view.phase() == MatchPhase.FREE_DAY
            && view.abilities().stream().anyMatch(ability -> ability.manual() && ability.availableNow());
        if (topic.equals("ability.limited")) return limitedAbilityExposed(view);
        if (topic.equals("prompt.new")) return actionSurfaceExposed() && visiblePromptControl && view.prompts().stream().anyMatch(prompt -> prompt.canAnswer());
        if (topic.equals("target.ordered") || topic.equals("ability.agreement") || topic.equals("ability.immediate")
                || topic.equals("ability.skip") || topic.equals("ability.charge") || topic.equals("ability.selected"))
            return actionSurfaceExposed() && tickCount - actionExposureTick <= 2 && visibleActionTopics.contains(topic);
        if (topic.startsWith("target.")) return inventoryExposed() && tickCount - actionExposureTick <= 2 && topic.equals(visibleTargetTopic);
        if (topic.startsWith("night.")) return isNight(view) && !ClientNightInput.from(view).pending();
        if (topic.equals("life.death")) return !view.alive();
        if (topic.equals("life.revival")) return revived && view.alive();
        if (topic.equals("role.changed")) return identityChanged && roleVisible;
        if (topic.equals("deduction.morning")) return view.phase() == MatchPhase.MORNING || view.phase() == MatchPhase.FREE_DAY;
        if (topic.equals("book.open")) return !roleVisible && (Minecraft.getInstance().gui.screen() == null || bookControlExposed());
        if (topic.equals("role.read")) return exposed(LetterKind.ROLE);
        if (topic.equals("goal.special")) return specialGoalVisible(view);
        if (topic.equals("letter.team")) return exposed(LetterKind.TEAM_DOSSIER);
        if (topic.equals("letter.safe_claims")) return exposed(LetterKind.SAFE_CLAIMS);
        if (topic.equals("information.read")) return exposed(LetterKind.INITIAL_INFORMATION) || exposed(LetterKind.ROLE_INFORMATION);
        if (topic.equals("information.uncertainty")) return exposed(LetterKind.INITIAL_INFORMATION) || exposed(LetterKind.ROLE_INFORMATION);
        if (topic.equals("information.neighbors")) return neighborInformationExposed();
        if (topic.startsWith("team.")) return roleVisible && view.ownRole() != null && topic.equals(switch (view.ownRole().team()) {
            case "GOOD" -> "team.good"; case "BAD" -> "team.evil"; case "NEUTRAL" -> "team.neutral"; default -> "";
        });
        return true;
    }

    static String urgentCandidate(PlayerGameView view) {
        if (view.vote() != null && view.vote().yourTurn() && view.vote().ticksRemaining() > 0
                && !PROGRESS.covered("vote.turn")) return "vote.turn";
        if (view.earlyEndVote() != null && view.earlyEndVote().active()
                && !PROGRESS.covered("meeting.early_end")) return "meeting.early_end";
        if (actionSurfaceExposed() && visiblePromptControl && view.prompts().stream().anyMatch(prompt -> prompt.canAnswer())
                && !PROGRESS.covered("prompt.new")) return "prompt.new";
        return null;
    }

    private static boolean destination(PlayerGameView view, net.methanium.veiled.map.model.position.PositionKind kind) {
        return view.requiredPosition() != null && view.requiredPosition().kind() == kind
            && !view.requiredPosition().atRequiredPosition();
    }

    private static boolean specialGoalVisible(PlayerGameView view) {
        return exposed(LetterKind.ROLE) && view.ownWinConditions().stream().anyMatch(key ->
            !key.equals("win.veiled.good.no_instigator") && !key.equals("win.veiled.bad.final_three"));
    }

    private static boolean meetingDiscussion(PlayerGameView view) {
        if (view.meeting() == null) return false;
        return view.meeting().state() == net.methanium.veiled.game.mechanics.meeting.MeetingState.DISCUSSION
            || view.meeting().state() == net.methanium.veiled.game.mechanics.meeting.MeetingState.NOMINATION_PENDING;
    }

}
