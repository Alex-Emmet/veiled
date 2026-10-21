package net.methanium.veiled.client.hud;

import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.ClientNightInput;
import net.methanium.veiled.network.view.PlayerGameView;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.network.notice.UiNoticePriority;

public final class ClientUiState {

    private static long clientTick;
    private static long phaseRemainingAtSync;
    private static long phaseSyncClientTick;
    private static long voteRemainingAtSync;
    private static long voteSyncClientTick;
    private static long earlyEndRemainingAtSync;
    private static long earlyEndSyncClientTick;
    private static long arrivalRemainingAtSync;
    private static long arrivalSyncClientTick;
    private static final UiNoticeQueue<Component> POPUPS = new UiNoticeQueue<>();
    private record SplashContent(Component title, Component subtitle) {}
    private static final UiNoticeQueue<SplashContent> SPLASHES = new UiNoticeQueue<>();
    public record ErrorNotice(long id, String action, Component operation, Component summary, java.util.List<Component> details) {
        public ErrorNotice { details = java.util.List.copyOf(details); }
    }
    private static long nextErrorId;
    private static final java.util.LinkedHashMap<Long, ErrorNotice> ERRORS = new java.util.LinkedHashMap<>();
    private static java.util.UUID noticeMatchId;
    private static TimedActionBar timedActionBar;
    private static boolean ownsActionBar;

    private ClientUiState() {}

    public static void onViewChanged(PlayerGameView previous, PlayerGameView current) {
        if (previous != null && !previous.matchId().equals(current.matchId())) previous = null;
        beginMatchNotices(current.matchId());
        phaseRemainingAtSync = current.ticksRemaining();
        phaseSyncClientTick = clientTick;
        arrivalRemainingAtSync = current.requiredPosition() == null ? 0 : current.requiredPosition().arrivalTicksRemaining();
        arrivalSyncClientTick = clientTick;

        if (current.vote() != null && current.vote().yourTurn()) {
            voteRemainingAtSync = current.vote().ticksRemaining();
            voteSyncClientTick = clientTick;
        }
        earlyEndRemainingAtSync = current.earlyEndVote().active() ? current.earlyEndVote().ticksRemaining() : 0;
        earlyEndSyncClientTick = clientTick;

        if (isMyVoteTurn(current) && !isMyVoteTurn(previous)) {
            if (current.clientTiming().votingPopupTicks() > 0) POPUPS.offer(new UiNotice<>("vote:" + current.selfId(), "vote",
                Component.translatable("hud.veiled.you_are_voting"), UiNoticePriority.REQUIRED_CHOICE, current.clientTiming().votingPopupTicks()));
        }
        if (!isMyVoteTurn(current)) POPUPS.invalidateGroup("vote");

        ClientNightInput before = ClientNightInput.from(previous);
        ClientNightInput after = ClientNightInput.from(current);
        if (!after.equals(before)) SPLASHES.invalidateGroup("decision");
        if (current.phase() == net.methanium.veiled.game.MatchPhase.GAME_END) {
            SPLASHES.invalidateGroup("phase");
            SPLASHES.invalidateGroup("nomination");
        }
        if (after.pending() && after.hasNewInputComparedTo(before)) {
            SPLASHES.invalidateGroup("decision");
            showSplash("decision:" + after, "decision", Component.translatable(after.hasRequiredChoice()
                ? "splash.veiled.night_decision.required" : "splash.veiled.night_decision.pending"),
                Component.translatable("splash.veiled.open_inventory", inventoryKey()),
                current.clientTiming().eventSplashTicks(), after.hasRequiredChoice() ? UiNoticePriority.REQUIRED_CHOICE : UiNoticePriority.INFORMATION);
            // New input takes precedence over a stale completion acknowledgement.
            timedActionBar = null;
        }
        if (before.pending() && !after.pending() && isNightPhase(current)) {
            timedActionBar = new TimedActionBar(Component.translatable("hud.veiled.night_decisions_complete"),
                net.methanium.veiled.game.TickMath.deadline(clientTick, current.clientTiming().eventSplashTicks()));
        }
        if (!after.pending()) SPLASHES.invalidateGroup("decision");
    }

    /** Presentation packets can arrive before the first player view of a match. */
    public static void beginMatchNotices(java.util.UUID matchId) {
        if (!matchId.equals(noticeMatchId)) {
            POPUPS.clear();
            SPLASHES.clear();
            timedActionBar = null;
            noticeMatchId = matchId;
        }
    }

    public static void tick(Minecraft minecraft) {
        clientTick++;
        POPUPS.tick();
        SPLASHES.tick();
        if (timedActionBar != null && clientTick >= timedActionBar.endTick()) timedActionBar = null;
        updateActionBar(minecraft);
    }

    public static long remainingTicks() {
        return Math.max(0, phaseRemainingAtSync - (clientTick - phaseSyncClientTick));
    }

    public static long voteRemainingTicks() {
        return Math.max(0, voteRemainingAtSync - (clientTick - voteSyncClientTick));
    }

    public static long arrivalRemainingTicks() {
        return Math.max(0, arrivalRemainingAtSync - (clientTick - arrivalSyncClientTick));
    }

    public static long earlyEndRemainingTicks() {
        return Math.max(0, earlyEndRemainingAtSync - (clientTick - earlyEndSyncClientTick));
    }

    public static Component popupText() {
        return POPUPS.current();
    }

    public static void showPopup(Component text, long durationTicks) {
        if (durationTicks > 0) POPUPS.offer(new UiNotice<>(text.getString(), "information", text,
            UiNoticePriority.INFORMATION, durationTicks));
    }

    public static void showSplash(Component title, Component subtitle, long durationTicks) {
        showSplash(title.getString() + subtitle.getString(), "information", title, subtitle, durationTicks, UiNoticePriority.INFORMATION);
    }
    public static void showSplash(String key, String group, Component title, Component subtitle,
            long durationTicks, UiNoticePriority priority) {
        if (group.equals("phase")) SPLASHES.invalidateGroup(group);
        if (durationTicks > 0) SPLASHES.offer(new UiNotice<>(key, group,
            new SplashContent(title, subtitle), priority, durationTicks));
    }

    public static Component splashTitle() { var current = SPLASHES.current(); return current == null ? null : current.title(); }
    public static Component splashSubtitle() { var current = SPLASHES.current(); return current == null ? null : current.subtitle(); }

    public static long showError(String action, Component operation, Component summary, java.util.List<Component> details) {
        long id = ++nextErrorId;
        ERRORS.put(id, new ErrorNotice(id, action, operation, summary, details));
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
            && (view.phase() == net.methanium.veiled.game.MatchPhase.NIGHT_SELECTION
                || view.phase() == net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION);
    }

    private static boolean isMyVoteTurn(PlayerGameView view) {
        return view != null
            && view.vote() != null
            && view.vote().yourTurn();
    }

    private static void updateActionBar(Minecraft minecraft) {
        if (minecraft.player == null) return;
        PlayerGameView view = ClientGameState.view();
        if (isMyVoteTurn(view) && voteRemainingTicks() > 0) {
            showOwnedActionBar(minecraft, voteCountdown(view));
            return;
        }
        if (view != null && view.earlyEndVote().active() && earlyEndRemainingTicks() > 0) {
            showOwnedActionBar(minecraft,
                Component.translatable("hud.veiled.early_end_countdown", formatDuration(earlyEndRemainingTicks())));
            return;
        }
        ClientNightInput nightInput = ClientNightInput.from(view);
        if (nightInput.pending()) {
            showOwnedActionBar(minecraft, Component.translatable(nightInput.hasRequiredChoice()
                ? "hud.veiled.night_decision_required" : "hud.veiled.night_decision_pending", inventoryKey()));
            return;
        }
        if (timedActionBar != null) {
            showOwnedActionBar(minecraft, timedActionBar.text());
            return;
        }
        if (view != null && view.requiredPosition() != null && view.requiredPosition().kind() != PositionKind.FREE) {
            Component message = positionMessage(view.requiredPosition().kind());
            if (net.methanium.veiled.client.navigation.ClientNavigationService.noRouteAvailable())
                message = message.copy().append(". ").append(Component.translatable("hud.veiled.navigation.no_route"));
            showOwnedActionBar(minecraft, arrivalRemainingTicks() > 0
                ? Component.translatable("hud.veiled.position.countdown", message, formatDuration(arrivalRemainingTicks())) : message);
            return;
        }
        clearActionBar(minecraft);
    }

    private static void showOwnedActionBar(Minecraft minecraft, Component component) {
        ownsActionBar = true;
        minecraft.player.sendOverlayMessage(component);
    }

    private static String formatDuration(long ticks) {
        long second = net.methanium.veiled.config.VeiledTicks.SECOND;
        long seconds = ticks / second, remainder = ticks % second;
        long tenths = (remainder * 10 + second - 1) / second;
        if (tenths >= 10) { seconds++; tenths = 0; }
        return tenths == 0 ? Long.toString(seconds) : seconds + "." + tenths;
    }

    private static Component voteCountdown(PlayerGameView view) {
        String duration = formatDuration(voteRemainingTicks());
        if (view.alive()) return Component.translatable("hud.veiled.vote_countdown", duration);
        if (view.deadYesVotesRemaining() == 0) {
            return Component.translatable("hud.veiled.vote_countdown.no_ghost_votes", duration);
        }
        return Component.translatable("hud.veiled.vote_countdown.ghost_votes", duration, view.deadYesVotesRemaining());
    }

    private static Component positionMessage(PositionKind kind) {
        return switch (kind) {
            case HOUSE -> Component.translatable("hud.veiled.position.house");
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
        ERRORS.clear();
    }

    public static void endMatch(Minecraft minecraft) {
        clearActionBar(minecraft);
        phaseRemainingAtSync = 0;
        phaseSyncClientTick = clientTick;
        voteRemainingAtSync = 0;
        voteSyncClientTick = clientTick;
        earlyEndRemainingAtSync = 0;
        arrivalRemainingAtSync = 0;
        earlyEndSyncClientTick = clientTick;
        POPUPS.clear();
        SPLASHES.clear();
        noticeMatchId = null;
        timedActionBar = null;
    }

    private record TimedActionBar(Component text, long endTick) {}
}
