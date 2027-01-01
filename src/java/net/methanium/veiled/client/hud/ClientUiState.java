package net.methanium.veiled.client.hud;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.navigation.ClientNavigationService;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.network.payload.match.SplashPayload;
import net.methanium.veiled.client.session.ClientNightInput;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.client.screen.inventory.VeiledScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.network.notice.UiNoticePriority;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.client.hud.PointingNomination;

public final class ClientUiState {

    private static long clientTick;
    private static final PromptCountdownState promptCountdowns = new PromptCountdownState();
    private static net.methanium.veiled.client.session.CountdownProjection phaseCountdown;
    private static net.methanium.veiled.client.session.CountdownProjection voteCountdown;
    private static net.methanium.veiled.client.session.CountdownProjection earlyEndCountdown;
    private static net.methanium.veiled.client.session.CountdownProjection arrivalCountdown;
    private static final UiNoticeQueue<NoticeContent> NOTICES = new UiNoticeQueue<>();
    private static final java.util.Set<String> receivedEvents = new java.util.HashSet<>();
    public record ErrorNotice(long id, String action, Component operation, Component summary, java.util.List<Component> details) {
        public ErrorNotice { details = java.util.List.copyOf(details); }
    }
    private static long nextErrorId;
    private static final int MAX_RETAINED_ERRORS = 64;
    private static final java.util.LinkedHashMap<Long, ErrorNotice> ERRORS = new java.util.LinkedHashMap<>();
    private static UUID activeNoticeMatch;
    private static final Set<UUID> endedMatches = new HashSet<>();
    private static final Map<UUID, List<SplashPayload>> earlySplashes = new LinkedHashMap<>();
    private static InteractionFeedback interactionFeedback;
    private static TimedActionBar timedActionBar;
    private static Component tableMessage;
    private static boolean ownsActionBar;

    private ClientUiState() {}
    public static void onViewChanged(PlayerGameView previous, PlayerGameView current) {
        if (previous != null && !previous.matchId().equals(current.matchId())) previous = null;
        if (endedMatches.contains(current.matchId())) return;
        acceptMatch(current.matchId());
        promptCountdowns.accept(current.matchId(), current.selfId(), current.prompts(), current.paused(), clientTick);
        phaseCountdown = net.methanium.veiled.client.session.CountdownProjection.sample(current.ticksRemaining(), clientTick, current.paused());
        arrivalCountdown = net.methanium.veiled.client.session.CountdownProjection.sample(
            current.requiredPosition() == null ? 0 : current.requiredPosition().arrivalTicksRemaining(), clientTick, current.paused());
        if (current.vote() != null && current.vote().yourTurn())
            voteCountdown = net.methanium.veiled.client.session.CountdownProjection.sample(current.vote().ticksRemaining(), clientTick, current.paused());
        else voteCountdown = null;
        earlyEndCountdown = net.methanium.veiled.client.session.CountdownProjection.sample(
            current.earlyEndVote().active() ? current.earlyEndVote().ticksRemaining() : 0, clientTick, current.paused());

        if (isMyVoteTurn(current) && !isMyVoteTurn(previous)) {
            if (current.clientTiming().votingPopupTicks() > 0) NOTICES.offer(new UiNotice<>("vote:" + current.selfId(), "vote",
                new NoticeContent.Popup(Component.translatable("hud.veiled.you_are_voting")), UiNoticePriority.REQUIRED_CHOICE, current.clientTiming().votingPopupTicks()));
        }
        if (!isMyVoteTurn(current)) NOTICES.invalidateGroup("vote");

        if (previous != null && previous.phase() != current.phase()) {
            NOTICES.removeIf(notice -> notice.group().equals("phase")
                && notice.content() instanceof NoticeContent.Splash splash && splash.originPhase() != current.phase());
        }
        if (current.phase() != MatchPhase.MEETING
                || current.meeting().currentNominee() == null) {
            NOTICES.invalidateGroup("nomination");
        }

        ClientNightInput before = ClientNightInput.from(previous);
        ClientNightInput after = ClientNightInput.from(current);
        if (!after.equals(before)) NOTICES.invalidateGroup("decision");
        if (current.phase() == net.methanium.veiled.game.session.state.MatchPhase.GAME_END) {
            NOTICES.invalidateGroup("phase");
            NOTICES.invalidateGroup("nomination");
        }
        if (after.pending() && after.hasNewInputComparedTo(before)) {
            NOTICES.invalidateGroup("decision");
            showSplash("decision:" + after, "decision", Component.translatable(after.hasRequiredChoice()
                ? "splash.veiled.night_decision.required" : "splash.veiled.night_decision.pending"),
                Component.translatable("splash.veiled.open_inventory", inventoryKey()),
                current.clientTiming().eventSplashTicks(), after.hasRequiredChoice() ? UiNoticePriority.REQUIRED_CHOICE : UiNoticePriority.INFORMATION,
                current.phase());
            // New input takes precedence over a stale completion acknowledgement.
            timedActionBar = null;
        }
        if (before.pending() && !after.pending() && isNightPhase(current)) {
            timedActionBar = new TimedActionBar(Component.translatable("hud.veiled.night_decisions_complete"),
                net.methanium.veiled.game.session.random.TickMath.deadline(clientTick, current.clientTiming().eventSplashTicks()));
        }
        if (previous != null && needsPositionGuidance(previous.requiredPosition())
                && current.requiredPosition() != null && current.requiredPosition().atRequiredPosition()
                && previous.requiredPosition().kind() == current.requiredPosition().kind()
                && current.clientTiming().eventSplashTicks() > 0) {
            timedActionBar = new TimedActionBar(Component.translatable("hud.veiled.navigation.arrived"),
                net.methanium.veiled.game.session.random.TickMath.deadline(clientTick, current.clientTiming().eventSplashTicks()));
        }
        if (!after.pending()) NOTICES.invalidateGroup("decision");
    }

    /** Only authoritative snapshots establish a match; presentation packets wait for them. */
    public static void acceptMatch(UUID matchId) {
        if (matchId == null || endedMatches.contains(matchId)) return;
        if (!matchId.equals(activeNoticeMatch)) {
            if (activeNoticeMatch != null) endedMatches.add(activeNoticeMatch);
            NOTICES.clear();
            receivedEvents.clear();
            interactionFeedback = null;
            timedActionBar = null;
            activeNoticeMatch = matchId;
            promptCountdowns.clear();
            phaseCountdown = null; voteCountdown = null; earlyEndCountdown = null; arrivalCountdown = null;
        }
        List<SplashPayload> buffered = earlySplashes.remove(matchId);
        earlySplashes.clear();
        if (buffered != null) buffered.forEach(ClientUiState::displaySplash);
    }

    public static boolean matchEnded(UUID matchId) { return endedMatches.contains(matchId); }

    public static void receiveSplash(SplashPayload payload) {
        if (endedMatches.contains(payload.matchId())) return;
        if (activeNoticeMatch == null) {
            // Bound both the number of unknown matches and the notices retained for each.
            if (!earlySplashes.containsKey(payload.matchId()) && earlySplashes.size() >= 4)
                earlySplashes.remove(earlySplashes.keySet().iterator().next());
            var buffered = earlySplashes.computeIfAbsent(payload.matchId(), id -> new ArrayList<>());
            if (buffered.size() >= 32) buffered.removeFirst();
            buffered.add(payload);
            return;
        }
        if (activeNoticeMatch.equals(payload.matchId())) displaySplash(payload);
    }

    private static void displaySplash(SplashPayload payload) {
        if ("phase".equals(payload.group())) {
            var current = ClientGameState.view();
            if (current != null && current.matchId().equals(payload.matchId())
                    && current.phase() != payload.originPhase()) return;
            var observer = ClientAudienceState.view();
            if (observer != null && observer.match().matchId().equals(payload.matchId())
                    && observer.match().phase() != payload.originPhase()) return;
        }
        showSplashEvent(payload.key(), payload.group(),
            payload.argument().isBlank() ? Component.translatable(payload.titleKey())
                : Component.translatable(payload.titleKey(), payload.argument().startsWith("role.veiled.")
                    ? Component.translatable(payload.argument()) : Component.literal(payload.argument())),
            payload.subtitleKey().isBlank() ? Component.empty() : Component.translatable(payload.subtitleKey()),
            payload.durationTicks(), payload.priority(), payload.originPhase());
    }

    public static void matchEnded(UUID id, Minecraft minecraft) {
        endedMatches.add(id);
        earlySplashes.remove(id);
        if (id.equals(activeNoticeMatch)) endMatch(minecraft);
    }

    public static void receiveInteractionFeedback(net.methanium.veiled.network.payload.gameplay.feedback.InteractionFeedbackPayload payload) {
        if (payload.matchId() != null && !payload.matchId().equals(activeNoticeMatch)) return;
        showInteractionFeedback(Component.translatable(payload.translationKey()), payload.durationTicks());
    }

    public static void tick(Minecraft minecraft) {
        tickNotices();
        // The table already shows the pending decision this notice asks the player to open.
        if (minecraft.gui.screen() instanceof VeiledScreen) NOTICES.invalidateGroup("decision");
        updateActionBar(minecraft);
    }

    static void tickNotices() {
        clientTick++;
        NOTICES.tick();
        if (timedActionBar != null && clientTick >= timedActionBar.endTick()) timedActionBar = null;
    }

    public static long clientTick() { return clientTick; }

    public static long promptRemainingTicks(UUID promptId) { return promptCountdowns.remaining(promptId, clientTick); }

    public static long remainingTicks() { return remaining(phaseCountdown); }
    public static long voteRemainingTicks() { return remaining(voteCountdown); }
    public static long arrivalRemainingTicks() { return remaining(arrivalCountdown); }
    public static long earlyEndRemainingTicks() { return remaining(earlyEndCountdown); }
    private static long remaining(net.methanium.veiled.client.session.CountdownProjection countdown) {
        return countdown == null ? 0 : countdown.remaining(clientTick);
    }

    public static Component popupText() {
        return currentNotice() instanceof NoticeContent.Popup popup ? popup.text() : null;
    }

    public static NoticeContent currentNotice() { return NOTICES.current(); }

    public static void showSplashEvent(String eventId, String group, Component title, Component subtitle,
            long durationTicks, UiNoticePriority priority, MatchPhase originPhase) {
        if (receivedEvents.add(eventId)) showSplash(eventId, group, title, subtitle, durationTicks, priority, originPhase);
    }

    public static void showPopup(Component text, long durationTicks) {
        if (durationTicks > 0) NOTICES.offer(new UiNotice<>(text.getString(), "information", new NoticeContent.Popup(text),
            UiNoticePriority.INFORMATION, durationTicks));
    }

    public static void showSplash(Component title, Component subtitle, long durationTicks) {
        showSplash(title.getString() + subtitle.getString(), "information", title, subtitle, durationTicks, UiNoticePriority.INFORMATION);
    }
    public static void showSplash(String key, String group, Component title, Component subtitle,
            long durationTicks, UiNoticePriority priority) {
        var view = ClientGameState.view();
        showSplash(key, group, title, subtitle, durationTicks, priority, view == null ? null : view.phase());
    }

    public static void showSplash(String key, String group, Component title, Component subtitle,
            long durationTicks, UiNoticePriority priority, MatchPhase originPhase) {
        if (group.equals("phase") || group.equals("nomination")) NOTICES.invalidateGroup(group);
        if (durationTicks > 0) NOTICES.offer(new UiNotice<>(key, group,
            new NoticeContent.Splash(title, subtitle, originPhase), priority, durationTicks));
    }

    public static Component splashTitle() { return currentNotice() instanceof NoticeContent.Splash splash ? splash.title() : null; }
    public static Component splashSubtitle() { return currentNotice() instanceof NoticeContent.Splash splash ? splash.subtitle() : null; }

    public static void showInteractionFeedback(Component message, long durationTicks) {
        if (durationTicks <= 0) return;
        interactionFeedback = new InteractionFeedback(message, durationTicks);
    }

    public static long showError(String action, Component operation, Component summary, java.util.List<Component> details) {
        long id = ++nextErrorId;
        ERRORS.put(id, new ErrorNotice(id, action, operation, summary, details));
        while (ERRORS.size() > MAX_RETAINED_ERRORS) ERRORS.remove(ERRORS.keySet().iterator().next());
        return id;
    }

    public static ErrorNotice lastError() { return ERRORS.isEmpty() ? null : ERRORS.lastEntry().getValue(); }
    public static void dismissError(long id) { ERRORS.remove(id); }
    public static int errorCount() { return ERRORS.size(); }
    public static java.util.List<ErrorNotice> errors() { return java.util.List.copyOf(ERRORS.values()); }

    private static Component inventoryKey() {
        return Minecraft.getInstance().options.keyInventory.getTranslatedKeyMessage();
    }

    private static boolean isNightPhase(PlayerGameView view) {
        return view != null
            && (view.phase() == net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION
                || view.phase() == net.methanium.veiled.game.session.state.MatchPhase.NIGHT_RESOLUTION);
    }

    private static boolean isMyVoteTurn(PlayerGameView view) {
        return view != null
            && view.vote() != null
            && view.vote().yourTurn();
    }

    private static void updateActionBar(Minecraft minecraft) {
        tableMessage = null;
        if (minecraft.player == null) return;
        PlayerGameView view = ClientGameState.view();
        if (view != null && view.paused()) {
            showOwnedActionBar(minecraft, Component.translatable("hud.veiled.match_paused"));
            return;
        }
        if (view != null && view.phase() == MatchPhase.MEETING && view.meeting().currentNominee() != null
                && (view.meeting().state() == net.methanium.veiled.game.mechanics.meeting.MeetingState.NOMINATION_PENDING
                    || view.meeting().state() == net.methanium.veiled.game.mechanics.meeting.MeetingState.VOTING)) {
            showOwnedActionBar(minecraft, voteMessage(view));
            return;
        }
        if (view != null && view.earlyEndVote().active() && earlyEndRemainingTicks() > 0) {
            showOwnedActionBar(minecraft,
                Component.translatable("hud.veiled.early_end_countdown", formatDuration(earlyEndRemainingTicks())));
            return;
        }
        if (interactionFeedback != null) {
            showOwnedActionBar(minecraft, interactionFeedback.text());
            long remaining = interactionFeedback.remainingVisibleTicks() - 1;
            interactionFeedback = remaining <= 0 ? null : new InteractionFeedback(interactionFeedback.text(), remaining);
            return;
        }
        ClientNightInput nightInput = ClientNightInput.from(view);
        if (nightInput.pending() && !(minecraft.gui.screen() instanceof VeiledScreen)) {
            showOwnedActionBar(minecraft, Component.translatable(nightInput.hasRequiredChoice()
                ? "hud.veiled.night_decision_required" : "hud.veiled.night_decision_pending", inventoryKey()));
            return;
        }
        var position = view == null ? null : view.requiredPosition();
        if (needsPositionGuidance(position)) {
            Component message = positionMessage(position.kind());
            String guidance = switch (ClientNavigationService.status()) {
                case NONE -> null;
                case FINDING -> "pending";
                case LOADING -> "loading";
                case REROUTING -> "rerouting";
                case CONTINUING -> "continuing";
                case NO_LEGAL_JOIN -> "no_legal_join";
                case BLOCKED -> "blocked";
                case UNREACHABLE -> "no_route";
                case UNAVAILABLE -> {
                    var failure = ClientNavigationService.assetFailure();
                    yield failure == null ? "unavailable" : switch (failure) {
                        case CAPACITY -> "unavailable_capacity";
                        case TIMEOUT -> "unavailable_timeout";
                        case INVALID_ARTIFACT -> "unavailable_artifact";
                        case LOCAL_STORAGE -> "unavailable_storage";
                        case TRANSPORT -> "unavailable_transport";
                    };
                }
                case ASCEND -> "ascend";
                case DESCEND -> "descend";
            };
            if (guidance != null)
                message = message.copy().append(" ").append(Component.translatable("hud.veiled.navigation." + guidance));
            showOwnedActionBar(minecraft, arrivalRemainingTicks() > 0
                ? Component.translatable("hud.veiled.position.countdown", message, formatDuration(arrivalRemainingTicks())) : message);
            return;
        }
        if (timedActionBar != null) {
            showOwnedActionBar(minecraft, timedActionBar.text());
            return;
        }
        Component prompt = PointingNomination.actionBarPrompt();
        if (prompt != null) {
            showOwnedActionBar(minecraft, prompt);
            return;
        }
        Component editorSave = ClientMapEditorState.nextSaveActionBarText();
        if (editorSave != null) {
            showOwnedActionBar(minecraft, editorSave);
            return;
        }
        clearActionBar(minecraft);
    }

    public static boolean needsPositionGuidance(net.methanium.veiled.network.view.gameplay.participant.PositionView position) {
        return position != null && position.kind() != PositionKind.FREE && !position.atRequiredPosition();
    }

    private static void showOwnedActionBar(Minecraft minecraft, Component component) {
        if (minecraft.gui.screen() instanceof VeiledScreen) {
            clearActionBar(minecraft);
            tableMessage = component;
            return;
        }
        ownsActionBar = true;
        minecraft.player.sendOverlayMessage(component);
    }

    /** The action bar text while the seating table covers its usual place. */
    public static Component tableMessage() { return tableMessage; }

    private static String formatDuration(long ticks) {
        long second = net.methanium.veiled.config.model.VeiledTicks.SECOND;
        long seconds = ticks / second, remainder = ticks % second;
        long tenths = (remainder * 10 + second - 1) / second;
        if (tenths >= 10) { seconds++; tenths = 0; }
        return tenths == 0 ? Long.toString(seconds) : seconds + "." + tenths;
    }

    private static Component voteMessage(PlayerGameView view) {
        var nominee = view.players().stream().filter(player -> player.id().equals(view.meeting().currentNominee()))
            .findFirst().orElseThrow();
        var self = view.players().stream().filter(player -> player.id().equals(view.selfId())).findFirst().orElseThrow();
        var locked = view.vote().lockedIntent();
        boolean yes = locked == null ? self.handState() == net.methanium.veiled.game.mechanics.meeting.HandState.UP
            : locked == net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent.YES;
        Component intent = Component.translatable(yes ? "hud.veiled.vote.yes" : "hud.veiled.vote.no")
            .withStyle(yes ? net.minecraft.ChatFormatting.GREEN : net.minecraft.ChatFormatting.RED);
        if (locked != null) return Component.translatable("hud.veiled.vote.after", intent, nominee.name());
        Component key = net.methanium.veiled.client.VeiledKeyMappings.TOGGLE_HAND.getTranslatedKeyMessage();
        Component action = Component.translatable(yes ? "hud.veiled.vote.lower" : "hud.veiled.vote.raise");
        return isMyVoteTurn(view)
            ? Component.translatable("hud.veiled.vote.during", formatDuration(voteRemainingTicks()), intent, nominee.name(), key, action)
            : Component.translatable("hud.veiled.vote.before", intent, nominee.name(), key, action);
    }

    private static Component positionMessage(PositionKind kind) {
        return switch (kind) {
            case HOUSE -> Component.translatable("hud.veiled.position.house");
            case MEETING_AREA -> Component.translatable("hud.veiled.position.meeting_area");
            case MEETING_SEAT -> Component.translatable("hud.veiled.position.meeting_seat");
            case EXECUTION_SLOT -> Component.translatable("hud.veiled.position.execution_slot");
            case FREE -> Component.empty();
        };
    }

    private static void clearActionBar(Minecraft minecraft) {
        if (!ownsActionBar || minecraft.player == null) {
            ownsActionBar = false;
            return;
        }
        minecraft.player.sendOverlayMessage(Component.empty());
        ownsActionBar = false;
    }

    public static void clear(Minecraft minecraft) {
        endMatch(minecraft);
        endedMatches.clear();
        earlySplashes.clear();
        ERRORS.clear();
    }

    public static void endMatch(Minecraft minecraft) {
        clearActionBar(minecraft);
        promptCountdowns.clear();
        phaseCountdown = null; voteCountdown = null; earlyEndCountdown = null; arrivalCountdown = null;
        NOTICES.clear();
        receivedEvents.clear();
        activeNoticeMatch = null;
        interactionFeedback = null;
        timedActionBar = null;
    }

    private record TimedActionBar(Component text, long endTick) {}
    private record InteractionFeedback(Component text, long remainingVisibleTicks) {}
}
