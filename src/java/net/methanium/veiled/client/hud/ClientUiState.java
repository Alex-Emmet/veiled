package net.methanium.veiled.client.hud;

import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.network.view.PlayerGameView;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.map.PositionKind;

public final class ClientUiState {
    private static final int MAX_VOTE_DOTS = 40;

    private static long clientTick;
    private static long phaseRemainingAtSync;
    private static long phaseSyncClientTick;
    private static long voteRemainingAtSync;
    private static long voteSyncClientTick;
    private static Popup popup;
    private static Splash splash;
    private static int lastVoteDots = -1;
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

        if (isMyVoteTurn(current) && !isMyVoteTurn(previous)) {
            showPopup(Component.translatable("hud.veiled.you_are_voting"), current.clientTiming().votingPopupTicks());
        }
    }

    public static void tick(Minecraft minecraft) {
        clientTick++;
        if (popup != null && clientTick >= popup.endTick()) popup = null;
        if (splash != null && clientTick >= splash.endTick()) splash = null;
        updateVoteActionBar(minecraft);
    }

    public static long remainingTicks() {
        return Math.max(0, phaseRemainingAtSync - (clientTick - phaseSyncClientTick));
    }

    public static long voteRemainingTicks() {
        return Math.max(0, voteRemainingAtSync - (clientTick - voteSyncClientTick));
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

    private static void updateVoteActionBar(Minecraft minecraft) {
        if (minecraft.player == null) return;
        PlayerGameView view = ClientGameState.view();
        if (!isMyVoteTurn(view)) {
            if (view != null && view.requiredPosition() != null
                    && view.requiredPosition().kind() != PositionKind.FREE) {
                PositionKind kind = view.requiredPosition().kind();
                if (kind != lastPositionPrompt) {
                    ownsActionBar = true;
                    lastPositionPrompt = kind;
                    minecraft.player.sendOverlayMessage(positionMessage(kind));
                }
            } else clearVoteActionBar(minecraft);
            return;
        }

        lastPositionPrompt = null;
        long remaining = voteRemainingTicks();
        long step = Math.max(1, view.vote().stepTicks());
        long dotsRequired = remaining / step + (remaining % step == 0 ? 0 : 1);
        int dots = (int) Math.min(MAX_VOTE_DOTS, dotsRequired);
        if (dots <= 0) {
            clearVoteActionBar(minecraft);
            return;
        }
        if (dots == lastVoteDots) return;

        lastVoteDots = dots;
        ownsActionBar = true;
        lastPositionPrompt = null;
        minecraft.player.sendOverlayMessage(Component.literal("\u2022".repeat(dots)));
    }

    private static Component positionMessage(PositionKind kind) {
        return switch (kind) {
            case HOUSE -> Component.translatable("hud.veiled.position.house");
            case MEETING_SEAT -> Component.translatable("hud.veiled.position.meeting_seat");
            case EXECUTION_SLOT -> Component.translatable("hud.veiled.position.execution_slot");
            case FREE, WAITING -> Component.empty();
        };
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
        lastPositionPrompt = null;
    }

    public static void clear(Minecraft minecraft) {
        clearVoteActionBar(minecraft);
        phaseRemainingAtSync = 0;
        phaseSyncClientTick = clientTick;
        voteRemainingAtSync = 0;
        voteSyncClientTick = clientTick;
        popup = null;
        splash = null;
        lastVoteDots = -1;
    }

    private record Popup(Component text, long endTick) {}
    private record Splash(Component title, Component subtitle, long endTick) {}
}
