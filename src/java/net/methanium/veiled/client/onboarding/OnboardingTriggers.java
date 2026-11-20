package net.methanium.veiled.client.onboarding;


import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.onboarding.OnboardingMatchContext.TargetOccurrence;
import net.methanium.veiled.client.session.ClientNightInput;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.minecraft.client.Minecraft;

final class OnboardingTriggers {
    static final OnboardingProgress PROGRESS = new OnboardingProgress();

    private final OnboardingRuntime runtime;

    OnboardingTriggers(OnboardingRuntime runtime) { this.runtime = runtime; }

    java.util.List<String> candidates(PlayerGameView view, Minecraft client) {
        var result = new java.util.ArrayList<String>();
        String urgent = urgentCandidate(view);
        if (urgent != null) result.add(urgent);
        if (destination(view, net.methanium.veiled.map.model.position.PositionKind.MEETING_SEAT)
                && !PROGRESS.covered("meeting.arrive")) result.add("meeting.arrive");
        if (destination(view, net.methanium.veiled.map.model.position.PositionKind.HOUSE)
                && !PROGRESS.covered("night.return_home")) result.add("night.return_home");
        if (nominated(view)
                && !PROGRESS.covered("meeting.nominated")) result.add("meeting.nominated");
        if (meetingDiscussion(view) && view.nomination().available()
                && (client.gui.screen() == null || runtime.exposures.inventoryExposed()) && !PROGRESS.covered("meeting.nominate")) result.add("meeting.nominate");
        if (meetingDiscussion(view) && !view.alive() && !PROGRESS.covered("vote.dead")) result.add("vote.dead");
        if (meetingDiscussion(view) && !PROGRESS.covered("vote.basics")) result.add("vote.basics");
        if (runtime.exposures.executionBoardExposed() && !PROGRESS.covered("meeting.board")) result.add("meeting.board");
        if (runtime.exposures.voteModifierExposed() && (view.vote() == null || view.vote().lockedIntent() == null)
                && !PROGRESS.covered("vote.modified")) result.add("vote.modified");
        if (runtime.participant.identityChanged && runtime.exposures.roleVisible && !PROGRESS.covered("role.changed")) result.add("role.changed");
        if (runtime.exposures.roleReadVisible && !runtime.exposures.roleLinkFollowed && runtime.exposures.exposed(LetterKind.ROLE) && !PROGRESS.covered("role.read")) result.add("role.read");
        if (runtime.exposures.roleDetailExposed() && !PROGRESS.covered("role.details")) result.add("role.details");
        if (runtime.exposures.roleVisible && view.ownRole() != null) {
            String team = switch (view.ownRole().team()) {
                case "GOOD" -> "team.good";
                case "BAD" -> "team.evil";
                case "NEUTRAL" -> "team.neutral";
                default -> null;
            };
            if (team != null && !PROGRESS.covered(team)) result.add(team);
        }
        if (specialGoalVisible(view) && !PROGRESS.covered("goal.special")) result.add("goal.special");
        if (runtime.exposures.teamLetterVisible && runtime.exposures.exposed(LetterKind.TEAM_DOSSIER) && !PROGRESS.covered("letter.team")) result.add("letter.team");
        if (runtime.exposures.rosterExposed() && !PROGRESS.covered("book.roster")) result.add("book.roster");
        if (runtime.exposures.referenceLinkExposed() && !PROGRESS.covered("role.read") && !PROGRESS.covered("book.links")) result.add("book.links");
        if (runtime.exposures.safeClaimsVisible && runtime.exposures.exposed(LetterKind.SAFE_CLAIMS) && !PROGRESS.covered("letter.safe_claims")) result.add("letter.safe_claims");
        if ((runtime.exposures.exposed(LetterKind.INITIAL_INFORMATION) || runtime.exposures.exposed(LetterKind.ROLE_INFORMATION))
                && !PROGRESS.covered("information.read")) result.add("information.read");
        if ((runtime.exposures.exposed(LetterKind.INITIAL_INFORMATION) || runtime.exposures.exposed(LetterKind.ROLE_INFORMATION))
                && !PROGRESS.covered("information.uncertainty")) result.add("information.uncertainty");
        if (runtime.exposures.neighborInformationExposed() && PROGRESS.covered("inventory.seats")
                && !PROGRESS.covered("information.neighbors")) result.add("information.neighbors");
        if (client.gui.screen() == null && !runtime.exposures.roleVisible && ClientBookReferenceState.viewForMatch(view.matchId()) != null
                && !PROGRESS.covered("book.open")) result.add("book.open");
        if (client.gui.screen() == null && OnboardingMatchContext.isNight(view) && ClientNightInput.from(view).pending()
                && !PROGRESS.covered("inventory.open")) result.add("night.open_inventory");
        if (client.gui.screen() == null && runtime.exposures.workspaceExitPending && runtime.exposures.roleVisible
                && !(OnboardingMatchContext.isNight(view) && ClientNightInput.from(view).pending()) && !PROGRESS.covered("inventory.open"))
            result.add("inventory.open");
        if (runtime.exposures.mapExposed() && !PROGRESS.covered("map.read")) result.add("map.read");
        if (runtime.exposures.chatExposed() && !PROGRESS.covered("chat.audience")) result.add("chat.audience");
        if (runtime.exposures.pickupExposed() && !PROGRESS.covered("item.pickup")) result.add("item.pickup");
        if (runtime.exposures.itemThrowExposed() && !PROGRESS.covered("item.throw")) result.add("item.throw");
        if (runtime.exposures.itemActionsExposed() && !PROGRESS.covered("item.actions")) result.add("item.actions");
        if (runtime.exposures.physicalDocumentExposed() && !PROGRESS.covered("document.read")) result.add("document.read");
        if (runtime.exposures.voiceReady() && !PROGRESS.covered("voice.setup")) result.add("voice.setup");
        if (runtime.exposures.notebookExposed() && !PROGRESS.covered("notebook.write")) result.add("notebook.write");
        if (runtime.exposures.shopExposed() && !PROGRESS.covered("shop.open")) result.add("shop.open");
        if (runtime.exposures.shopCancellationExposed() && !PROGRESS.covered("shop.cancel")) result.add("shop.cancel");
        if (runtime.exposures.inventoryExposed() && !PROGRESS.covered("inventory.seats")) result.add("inventory.seats");
        if (runtime.exposures.bookControlExposed() && !runtime.exposures.roleVisible && ClientBookReferenceState.viewForMatch(view.matchId()) != null
                && !PROGRESS.covered("book.open")) result.add("book.open");
        if (runtime.exposures.actionSurfaceExposed() && runtime.exposures.tickCount - runtime.exposures.actionExposureTick <= 2) {
            if (runtime.exposures.visibleAbilityControl && !PROGRESS.covered("ability.find") && view.abilities().stream().anyMatch(ability -> ability.manual() && ability.availableNow())) result.add("ability.find");
            if (runtime.exposures.visibleAbilityControl && view.phase() == MatchPhase.FREE_DAY && !PROGRESS.covered("ability.day")
                    && view.abilities().stream().anyMatch(ability -> ability.manual() && ability.availableNow())) result.add("ability.day");
            if (runtime.exposures.limitedAbilityExposed(view) && !PROGRESS.covered("ability.limited")) result.add("ability.limited");
            if (runtime.exposures.inventoryExposed() && runtime.exposures.visibleTargetTopic != null && runtime.exposures.visibleTargetHandle != null && !PROGRESS.covered(runtime.exposures.visibleTargetTopic)
                    && !runtime.participant.retiredTargets.contains(new TargetOccurrence(runtime.exposures.visibleTargetHandle, view.round(), runtime.exposures.visibleTargetTopic))) result.add(runtime.exposures.visibleTargetTopic);
            for (String topic : new String[] { "target.ordered", "ability.agreement", "ability.immediate", "ability.skip", "ability.charge", "ability.selected" })
                if (runtime.exposures.visibleActionTopics.contains(topic) && !PROGRESS.covered(topic)) result.add(topic);
        }
        if (OnboardingMatchContext.isNight(view) && !ClientNightInput.from(view).pending()) {
            String topic = runtime.participant.nightCompleted ? "night.complete" : "night.none";
            if (!PROGRESS.covered(topic)) result.add(topic);
        }
        if (!view.alive() && !PROGRESS.covered("life.death")) result.add("life.death");
        if (runtime.participant.revived && view.alive() && !PROGRESS.covered("life.revival")) result.add("life.revival");
        if ((view.phase() == MatchPhase.MORNING || view.phase() == MatchPhase.FREE_DAY)
                && !PROGRESS.covered("deduction.morning")) result.add("deduction.morning");
        runtime.surfaces.candidates(true).stream().filter(clip -> !PROGRESS.covered(clip)).forEach(result::add);
        return java.util.List.copyOf(result);
    }

    boolean relevant(String topic, PlayerGameView view) {
        if (java.util.Set.of("ability.pending", "ability.locked", "shop.delivery", "document.seal", "document.mail",
                "document.will", "document.contract", "item.fingerprints", "camera.equipment", "camera.capture",
                "camera.development", "camera.view", "error.inbox", "meeting.board_rules", "voice.audience").contains(topic))
            return runtime.surfaces.current(topic) != null;

        if (topic.equals("meeting.arrive")) return destination(view, net.methanium.veiled.map.model.position.PositionKind.MEETING_SEAT);
        if (topic.equals("night.return_home")) return destination(view, net.methanium.veiled.map.model.position.PositionKind.HOUSE);
        if (topic.equals("map.read")) return runtime.exposures.mapExposed();
        if (topic.equals("chat.audience")) return runtime.exposures.chatExposed();
        if (topic.equals("book.roster")) return runtime.exposures.rosterExposed();
        if (topic.equals("book.links")) return runtime.exposures.referenceLinkExposed();
        if (topic.equals("item.pickup")) return runtime.exposures.pickupExposed();
        if (topic.equals("item.throw")) return runtime.exposures.itemThrowExposed();
        if (topic.equals("item.actions")) return runtime.exposures.itemActionsExposed();
        if (topic.equals("document.read")) return runtime.exposures.physicalDocumentExposed() && (runtime.participant.activeDocument == null
            || runtime.participant.activeDocument.screen() == runtime.exposures.physicalDocument.screen() && runtime.participant.activeDocument.id().equals(runtime.exposures.physicalDocument.id())
                && runtime.participant.activeDocument.revision() == runtime.exposures.physicalDocument.revision());
        if (topic.equals("voice.setup")) return runtime.exposures.voiceReady();
        if (topic.equals("role.details")) return runtime.exposures.roleDetailExposed();
        if (topic.equals("inventory.open")) return runtime.exposures.workspaceExitPending && runtime.exposures.roleVisible && Minecraft.getInstance().gui.screen() == null;
        if (topic.equals("night.open_inventory")) return OnboardingMatchContext.isNight(view) && ClientNightInput.from(view).pending() && Minecraft.getInstance().gui.screen() == null;
        if (topic.equals("notebook.write")) return runtime.exposures.notebookExposed();
        if (topic.equals("vote.turn")) return view.vote() != null && view.vote().yourTurn() && view.vote().ticksRemaining() > 0;
        if (topic.equals("meeting.early_end")) return view.earlyEndVote() != null && view.earlyEndVote().active();
        if (topic.equals("meeting.nominated")) return nominated(view);
        if (topic.equals("meeting.nominate")) return meetingDiscussion(view) && view.nomination().available()
            && (Minecraft.getInstance().gui.screen() == null || runtime.exposures.inventoryExposed());
        if (topic.equals("vote.dead")) return meetingDiscussion(view) && !view.alive();
        if (topic.equals("vote.basics")) return meetingDiscussion(view);
        if (topic.equals("meeting.board")) return runtime.exposures.executionBoardExposed() && view.meeting() != null
            && !view.meeting().boardOccupants().isEmpty();
        if (topic.equals("vote.modified")) return runtime.exposures.voteModifierExposed() && (view.vote() == null || view.vote().lockedIntent() == null);
        if (topic.equals("shop.open")) return runtime.exposures.shopExposed();
        if (topic.equals("shop.cancel")) return runtime.exposures.shopCancellationExposed();
        if (topic.equals("inventory.seats")) return runtime.exposures.inventoryExposed();
        if (topic.equals("ability.find")) return runtime.exposures.actionSurfaceExposed() && runtime.exposures.visibleAbilityControl && view.abilities().stream().anyMatch(ability -> ability.manual() && ability.availableNow());
        if (topic.equals("ability.day")) return runtime.exposures.actionSurfaceExposed() && runtime.exposures.visibleAbilityControl && view.phase() == MatchPhase.FREE_DAY
            && view.abilities().stream().anyMatch(ability -> ability.manual() && ability.availableNow());
        if (topic.equals("ability.limited")) return runtime.exposures.limitedAbilityExposed(view);
        if (topic.equals("prompt.new")) return runtime.exposures.actionSurfaceExposed() && runtime.exposures.visiblePromptControl && view.prompts().stream().anyMatch(prompt -> prompt.canAnswer());
        if (topic.equals("target.ordered") || topic.equals("ability.agreement") || topic.equals("ability.immediate")
                || topic.equals("ability.skip") || topic.equals("ability.charge") || topic.equals("ability.selected"))
            return runtime.exposures.actionSurfaceExposed() && runtime.exposures.tickCount - runtime.exposures.actionExposureTick <= 2 && runtime.exposures.visibleActionTopics.contains(topic);
        if (topic.startsWith("target.")) return runtime.exposures.inventoryExposed() && runtime.exposures.tickCount - runtime.exposures.actionExposureTick <= 2 && topic.equals(runtime.exposures.visibleTargetTopic);
        if (topic.startsWith("night.")) return OnboardingMatchContext.isNight(view) && !ClientNightInput.from(view).pending();
        if (topic.equals("life.death")) return !view.alive();
        if (topic.equals("life.revival")) return runtime.participant.revived && view.alive();
        if (topic.equals("role.changed")) return runtime.participant.identityChanged && runtime.exposures.roleVisible;
        if (topic.equals("deduction.morning")) return view.phase() == MatchPhase.MORNING || view.phase() == MatchPhase.FREE_DAY;
        if (topic.equals("book.open")) return !runtime.exposures.roleVisible && (Minecraft.getInstance().gui.screen() == null || runtime.exposures.bookControlExposed());
        if (topic.equals("role.read")) return runtime.exposures.exposed(LetterKind.ROLE);
        if (topic.equals("goal.special")) return specialGoalVisible(view);
        if (topic.equals("letter.team")) return runtime.exposures.exposed(LetterKind.TEAM_DOSSIER);
        if (topic.equals("letter.safe_claims")) return runtime.exposures.exposed(LetterKind.SAFE_CLAIMS);
        if (topic.equals("information.read")) return runtime.exposures.exposed(LetterKind.INITIAL_INFORMATION) || runtime.exposures.exposed(LetterKind.ROLE_INFORMATION);
        if (topic.equals("information.uncertainty")) return runtime.exposures.exposed(LetterKind.INITIAL_INFORMATION) || runtime.exposures.exposed(LetterKind.ROLE_INFORMATION);
        if (topic.equals("information.neighbors")) return runtime.exposures.neighborInformationExposed();
        if (topic.startsWith("team.")) return runtime.exposures.roleVisible && view.ownRole() != null && topic.equals(switch (view.ownRole().team()) {
            case "GOOD" -> "team.good"; case "BAD" -> "team.evil"; case "NEUTRAL" -> "team.neutral"; default -> "";
        });
        return true;
    }

    String urgentCandidate(PlayerGameView view) {
        if (view.vote() != null && view.vote().yourTurn() && view.vote().ticksRemaining() > 0
                && !PROGRESS.covered("vote.turn")) return "vote.turn";
        if (view.earlyEndVote() != null && view.earlyEndVote().active()
                && !PROGRESS.covered("meeting.early_end")) return "meeting.early_end";
        if (runtime.exposures.actionSurfaceExposed() && runtime.exposures.visiblePromptControl && view.prompts().stream().anyMatch(prompt -> prompt.canAnswer())
                && !PROGRESS.covered("prompt.new")) return "prompt.new";
        return null;
    }

    private static boolean destination(PlayerGameView view, net.methanium.veiled.map.model.position.PositionKind kind) {
        return view.requiredPosition() != null && view.requiredPosition().kind() == kind
            && !view.requiredPosition().atRequiredPosition();
    }

    private boolean specialGoalVisible(PlayerGameView view) {
        return runtime.exposures.exposed(LetterKind.ROLE) && view.ownWinConditions().stream().anyMatch(key ->
            !key.equals("win.veiled.good.no_instigator") && !key.equals("win.veiled.bad.final_three"));
    }

    private static boolean meetingDiscussion(PlayerGameView view) {
        if (view.phase() != MatchPhase.MEETING || view.meeting() == null) return false;
        return view.meeting().state() == net.methanium.veiled.game.mechanics.meeting.MeetingState.DISCUSSION
            || view.meeting().state() == net.methanium.veiled.game.mechanics.meeting.MeetingState.NOMINATION_PENDING;
    }

    private static boolean nominated(PlayerGameView view) {
        return view.phase() == MatchPhase.MEETING && view.meeting() != null
            && view.selfId().equals(view.meeting().currentNominee());
    }

}
