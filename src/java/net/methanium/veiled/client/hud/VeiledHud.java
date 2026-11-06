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
        if (net.methanium.veiled.client.ClientMatchLifecycleState.returningToLobby()) {
            renderLabel(graphics, Component.translatable("hud.veiled.returning_to_lobby"));
        } else if (view != null) renderTimer(graphics, view);
        if (view != null && view.phase() == MatchPhase.NIGHT_SELECTION) {
            long remaining = net.methanium.veiled.client.ClientNightInput.from(view).total();
            if (remaining > 0) {
                var label = Component.translatable("hud.veiled.decisions_remaining", remaining);
                var font = Minecraft.getInstance().font;
                graphics.text(font, label, (graphics.guiWidth() - font.width(label)) / 2, 26, 0xFFFFFFAA, true);
            }
        }
        var observer = net.methanium.veiled.client.ClientAudienceState.view();
        if (observer != null) {
            var label = Component.translatable(observer.mode() == net.methanium.veiled.server.audience.ObserverMode.ADMIN
                ? "hud.veiled.observe.admin" : "hud.veiled.observe.title").append(" · ").append(Component.translatable(
                    "hud.veiled.phase." + net.methanium.veiled.client.screen.ObserverScreen.phaseKey(observer.match())));
            long remaining = net.methanium.veiled.client.ClientAudienceState.remainingTicks();
            if (remaining >= 0) label.append("  " + formatTicks(remaining));
            renderText(graphics, label);
            graphics.text(Minecraft.getInstance().font, Component.translatable("hud.veiled.observe.open",
                net.methanium.veiled.client.VeiledKeyMappings.OPEN_BOOK_AND_LETTER.getTranslatedKeyMessage()), 8, 26, 0xFFBFC3CA, true);
        }
        if (Minecraft.getInstance().gui.screen() == null) VeiledNotificationRenderer.render(graphics);
        renderThrowCharge(graphics);
    }

    private static void renderThrowCharge(GuiGraphicsExtractor graphics) {
        if (!net.methanium.veiled.client.item.VeiledItemInputController.charging()) return;
        Minecraft client = Minecraft.getInstance();
        if (client.gui.screen() != null) return;
        int stage = net.methanium.veiled.item.ItemThrowTuning.stageForTicks(
            net.methanium.veiled.client.item.VeiledItemInputController.chargeTicks());
        int width = 100, height = 6;
        int x = (graphics.guiWidth() - width) / 2;
        int y = graphics.guiHeight() - 65;
        int filled = width * stage / net.methanium.veiled.item.ItemThrowTuning.MAX_STAGES;
        graphics.fill(x, y, x + width, y + height, 0x99000000);
        graphics.fill(x, y, x + filled, y + height, 0xFFE0E0E0);
        Component label = Component.translatable("hud.veiled.item.charge",
            stage + "/" + net.methanium.veiled.item.ItemThrowTuning.MAX_STAGES);
        graphics.text(client.font, label,
            (graphics.guiWidth() - client.font.width(label)) / 2, y - 12, 0xFFFFFFFF, true);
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

    private static Component timerLabel(PlayerGameView view) {
        return net.methanium.veiled.client.MatchPhaseText.text(view.phase(), view.meeting().state());
    }

    private static String formatTicks(long ticks) {
        long seconds = (ticks + TICKS_PER_SECOND - 1) / TICKS_PER_SECOND;
        return "%d:%02d".formatted(seconds / 60, seconds % 60);
    }
}
