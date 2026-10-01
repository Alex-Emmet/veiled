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
        renderSplash(graphics);
    }

    private static void renderTimer(GuiGraphicsExtractor graphics, PlayerGameView view) {
        if (view.phase() == MatchPhase.MEETING
                && view.meeting().state() == MeetingState.VOTING) {
            renderLabel(graphics, Component.translatable("hud.veiled.phase.voting"));
            return;
        }

        long ticks = ClientUiState.remainingTicks();
        if (view.ticksRemaining() < 0) {
            renderLabel(graphics, timerLabel(view));
            return;
        }
        Component text = Component.empty().append(timerLabel(view)).append(
            Component.literal("  " + formatTicks(ticks)));
        renderText(graphics, text);
    }

    private static void renderLabel(GuiGraphicsExtractor graphics, Component label) {
        renderText(graphics, label);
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

    private static void renderSplash(GuiGraphicsExtractor graphics) {
        Component title = ClientUiState.splashTitle();
        if (title == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        int titleWidth = minecraft.font.width(title);
        int x = (graphics.guiWidth() - titleWidth) / 2;
        int y = graphics.guiHeight() / 2 - 20;
        graphics.text(minecraft.font, title, x, y, 0xFFFFFFFF, true);
        Component subtitle = ClientUiState.splashSubtitle();
        if (subtitle != null && !subtitle.getString().isBlank()) {
            int width = minecraft.font.width(subtitle);
            graphics.text(minecraft.font, subtitle,
                (graphics.guiWidth() - width) / 2,
                y + minecraft.font.lineHeight + 6, 0xFFDDDDDD, true);
        }
    }

    private static Component timerLabel(PlayerGameView view) {
        if (view.phase() != MatchPhase.MEETING) {
            return switch (view.phase()) {
                case STARTING -> Component.translatable("hud.veiled.phase.night");
                case MORNING -> Component.translatable("hud.veiled.phase.morning");
                case FREE_DAY -> Component.translatable("hud.veiled.phase.free_day");
                case RETURN_HOME -> Component.translatable("hud.veiled.phase.return_home");
                case NIGHT_SELECTION, NIGHT_RESOLUTION -> Component.translatable("hud.veiled.phase.night");
                case GAME_END -> Component.translatable("hud.veiled.phase.game_end");
                case MEETING -> Component.translatable("hud.veiled.phase.discussion");
            };
        }
        return switch (view.meeting().state()) {
            case POSITIONING -> Component.translatable("hud.veiled.phase.meeting_positioning");
            case DISCUSSION -> Component.translatable("hud.veiled.phase.discussion");
            case NOMINATION_PENDING -> Component.translatable("hud.veiled.phase.nomination");
            case RETURNING_TO_SEATS -> Component.translatable("hud.veiled.phase.returning_to_seats");
            case VOTING -> Component.translatable("hud.veiled.phase.voting");
            case EXECUTION_POSITIONING -> Component.translatable("hud.veiled.phase.execution_positioning");
            case EXECUTING -> Component.translatable("hud.veiled.phase.execution");
            case FINISHED -> Component.translatable("hud.veiled.phase.discussion");
        };
    }

    private static String formatTicks(long ticks) {
        long seconds = (ticks + TICKS_PER_SECOND - 1) / TICKS_PER_SECOND;
        return "%d:%02d".formatted(seconds / 60, seconds % 60);
    }
}
