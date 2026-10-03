package net.methanium.veiled.client.hud;

import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.network.view.PlayerGameView;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.map.PositionKind;

public final class ClientUiState {

    private static long clientTick;
    private static long phaseRemainingAtSync;
    private static long phaseSyncClientTick;
    private static long voteRemainingAtSync;
    private static long voteSyncClientTick;
    private static long earlyEndRemainingAtSync;
    private static long earlyEndSyncClientTick;
    private static Popup popup;
    private static Splash splash;
    private static String lastActionBarText;
    private static boolean ownsActionBar;
    private static PositionKind lastPositionPrompt;

    private ClientUiState() {}

    public static void onViewChanged(PlayerGameView previous, PlayerGameView current) {
        phaseRemainingAtSync = current.ticksRemaining();
        phaseSyncClientTick = clientTick;

        if (current.vote() != null && current.vote().yourTurn()) {
            voteRemainingAtSync = current.vote().ticksRemaining();
            voteSyncClientTick = clientTick;
        }
        earlyEndRemainingAtSync = current.earlyEndVote().active() ? current.earlyEndVote().ticksRemaining() : 0;
        earlyEndSyncClientTick = clientTick;

        if (isMyVoteTurn(current) && !isMyVoteTurn(previous)) {
            showPopup(Component.translatable("hud.veiled.you_are_voting"), current.clientTiming().votingPopupTicks());
        }
    }

    public static void tick(Minecraft minecraft) {
        clientTick++;
        if (popup != null && clientTick >= popup.endTick()) popup = null;
        if (splash != null && clientTick >= splash.endTick()) splash = null;
        updateActionBar(minecraft);
    }

    public static long remainingTicks() {
        return Math.max(0, phaseRemainingAtSync - (clientTick - phaseSyncClientTick));
    }

    public static long voteRemainingTicks() {
        return Math.max(0, voteRemainingAtSync - (clientTick - voteSyncClientTick));
    }

    public static long earlyEndRemainingTicks() {
        return Math.max(0, earlyEndRemainingAtSync - (clientTick - earlyEndSyncClientTick));
    }

    public static Component popupText() {
        return popup == null ? null : popup.text();
    }

    public static void showPopup(Component text, long durationTicks) {
        popup = new Popup(text, net.methanium.veiled.game.TickMath.deadline(clientTick, durationTicks));
    }

    public static void showSplash(Component title, Component subtitle, long durationTicks) {
        splash = new Splash(title, subtitle, net.methanium.veiled.game.TickMath.deadline(clientTick, durationTicks));
    }
    public static Component splashTitle() { return splash == null ? null : splash.title(); }
    public static Component splashSubtitle() { return splash == null ? null : splash.subtitle(); }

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
        if (view != null && view.requiredPosition() != null && view.requiredPosition().kind() != PositionKind.FREE) {
            PositionKind kind = view.requiredPosition().kind();
            if (kind != lastPositionPrompt) {
                showOwnedActionBar(minecraft, positionMessage(kind));
                lastPositionPrompt = kind;
            }
            return;
        }
        clearActionBar(minecraft);
    }

    private static void showOwnedActionBar(Minecraft minecraft, Component component) {
        String text = component.getString();
        if (text.equals(lastActionBarText)) return;
        lastActionBarText = text;
        ownsActionBar = true;
        lastPositionPrompt = null;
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
            lastActionBarText = null;
            lastPositionPrompt = null;
            ownsActionBar = false;
            return;
        }
        minecraft.player.sendOverlayMessage(Component.empty());
        ownsActionBar = false;
        lastActionBarText = null;
        lastPositionPrompt = null;
    }

    public static void clear(Minecraft minecraft) {
        clearActionBar(minecraft);
        phaseRemainingAtSync = 0;
        phaseSyncClientTick = clientTick;
        voteRemainingAtSync = 0;
        voteSyncClientTick = clientTick;
        earlyEndRemainingAtSync = 0;
        earlyEndSyncClientTick = clientTick;
        popup = null;
        splash = null;
        lastActionBarText = null;
    }

    private record Popup(Component text, long endTick) {}
    private record Splash(Component title, Component subtitle, long endTick) {}
}
