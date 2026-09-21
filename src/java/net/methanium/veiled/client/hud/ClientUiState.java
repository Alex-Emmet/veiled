package net.methanium.veiled.client.hud;

import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.network.view.PlayerGameView;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public final class ClientUiState {
    private static final int VOTE_STEP_TICKS = 5;
    private static final int MAX_VOTE_DOTS = 40;

    private static long clientTick;
    private static long remainingAtSync;
    private static long syncClientTick;
    private static Popup popup;
    private static int lastVoteDots = -1;
    private static boolean ownsActionBar;

    private ClientUiState() {}

    public static void onViewChanged(PlayerGameView previous, PlayerGameView current) {
        remainingAtSync = current.ticksRemaining();
        syncClientTick = clientTick;

        if (isMyVoteTurn(current) && !isMyVoteTurn(previous)) {
            showPopup(Component.translatable("hud.veiled.you_are_voting"), 20);
        }
    }

    public static void tick(Minecraft minecraft) {
        clientTick++;
        if (popup != null && clientTick >= popup.endTick()) popup = null;
        updateVoteActionBar(minecraft);
    }

    public static long remainingTicks() {
        return Math.max(0, remainingAtSync - (clientTick - syncClientTick));
    }

    public static Component popupText() {
        return popup == null ? null : popup.text();
    }

    public static void showPopup(Component text, long durationTicks) {
        popup = new Popup(text, clientTick + durationTicks);
    }

    private static boolean isMyVoteTurn(PlayerGameView view) {
        return view != null
            && view.meeting() != null
            && view.meeting().state() == MeetingState.VOTING
            && view.meeting().currentVoter() != null
            && view.selfId().equals(view.meeting().currentVoter());
    }

    private static void updateVoteActionBar(Minecraft minecraft) {
        if (minecraft.player == null) return;
        PlayerGameView view = ClientGameState.view();
        if (!isMyVoteTurn(view)) {
            clearVoteActionBar(minecraft);
            return;
        }

        long remaining = remainingTicks();
        int dots = (int) Math.min(
            MAX_VOTE_DOTS,
            (remaining + VOTE_STEP_TICKS - 1) / VOTE_STEP_TICKS
        );
        if (dots <= 0) {
            clearVoteActionBar(minecraft);
            return;
        }
        if (dots == lastVoteDots) return;

        lastVoteDots = dots;
        ownsActionBar = true;
        minecraft.player.sendOverlayMessage(Component.literal("\u2022".repeat(dots)));
    }

    private static void clearVoteActionBar(Minecraft minecraft) {
        if (!ownsActionBar || minecraft.player == null) {
            lastVoteDots = -1;
            ownsActionBar = false;
            return;
        }
        minecraft.player.sendOverlayMessage(Component.empty());
        ownsActionBar = false;
        lastVoteDots = -1;
    }

    public static void clear(Minecraft minecraft) {
        clearVoteActionBar(minecraft);
        remainingAtSync = 0;
        syncClientTick = clientTick;
        popup = null;
        lastVoteDots = -1;
    }

    private record Popup(Component text, long endTick) {}
}
