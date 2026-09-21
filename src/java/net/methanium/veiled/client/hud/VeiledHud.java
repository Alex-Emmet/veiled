package net.methanium.veiled.client.hud;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.network.view.PlayerGameView;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

public final class VeiledHud {
    private static final long TICKS_PER_SECOND = 20;

    private VeiledHud() {}

    public static void register() {
        HudElementRegistry.attachElementBefore(
            VanillaHudElements.CHAT,
            Veiled.id("game_hud"),
            VeiledHud::render
        );
    }

    private static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        PlayerGameView view = ClientGameState.view();
        if (view == null) return;
        renderTimer(graphics, view);
        renderPopup(graphics);
    }

    private static void renderTimer(GuiGraphicsExtractor graphics, PlayerGameView view) {
        if (view.phase() == MatchPhase.MEETING
                && view.meeting().state() == MeetingState.VOTING) {
            renderLabel(graphics, "VOTING");
            return;
        }

        long ticks = ClientUiState.remainingTicks();
        Component text = Component.literal(timerLabel(view) + "  " + formatTicks(ticks));
        renderText(graphics, text);
    }

    private static void renderLabel(GuiGraphicsExtractor graphics, String label) {
        renderText(graphics, Component.literal(label));
    }

    private static void renderText(GuiGraphicsExtractor graphics, Component text) {
        Minecraft minecraft = Minecraft.getInstance();
        int textWidth = minecraft.font.width(text);
        int x = (graphics.guiWidth() - textWidth) / 2;
        int y = 8;
        graphics.fill(
            x - 4,
            y - 3,
            x + textWidth + 4,
            y + minecraft.font.lineHeight + 3,
            0xA0000000
        );
        graphics.text(minecraft.font, text, x, y, 0xFFFFFFFF, true);
    }

    private static void renderPopup(GuiGraphicsExtractor graphics) {
        Component popup = ClientUiState.popupText();
        if (popup == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        int textWidth = minecraft.font.width(popup);
        int x = (graphics.guiWidth() - textWidth) / 2;
        int y = graphics.guiHeight() / 2 - 35;
        graphics.fill(
            x - 8,
            y - 6,
            x + textWidth + 8,
            y + minecraft.font.lineHeight + 6,
            0xC0000000
        );
        graphics.text(minecraft.font, popup, x, y, 0xFFFFFFFF, true);
    }

    private static String timerLabel(PlayerGameView view) {
        if (view.phase() != MatchPhase.MEETING) {
            return switch (view.phase()) {
                case MORNING -> "MORNING";
                case FREE_DAY -> "FREE DAY";
                case EVENING -> "EVENING";
                case RETURN_HOME -> "RETURN HOME";
                case NIGHT_SELECTION -> "NIGHT";
                case NIGHT_RESOLUTION -> "NIGHT";
                case GAME_END -> "GAME END";
                case MEETING -> "MEETING";
            };
        }
        return switch (view.meeting().state()) {
            case POSITIONING -> "MEETING";
            case DISCUSSION -> "DISCUSSION";
            case NOMINATION_PENDING -> "NOMINATION";
            case VOTING -> "VOTING";
            case EXECUTING -> "EXECUTION";
            case FINISHED -> "MEETING";
        };
    }

    private static String formatTicks(long ticks) {
        long seconds = (ticks + TICKS_PER_SECOND - 1) / TICKS_PER_SECOND;
        return "%d:%02d".formatted(seconds / 60, seconds % 60);
    }
}
