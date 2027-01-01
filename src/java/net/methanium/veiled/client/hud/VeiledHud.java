package net.methanium.veiled.client.hud;

import net.methanium.veiled.client.screen.inventory.InventoryOpeningScreen;
import net.methanium.veiled.client.screen.inventory.VeiledScreen;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.session.*;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import java.util.Comparator;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.participant.PendingPromptView;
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
        // The seating table reaches down to the hotbar.
        for (var bar : java.util.List.of(VanillaHudElements.ARMOR_BAR, VanillaHudElements.HEALTH_BAR, VanillaHudElements.FOOD_BAR, VanillaHudElements.AIR_BAR,
                VanillaHudElements.MOUNT_HEALTH, VanillaHudElements.INFO_BAR, VanillaHudElements.EXPERIENCE_LEVEL))
            HudElementRegistry.replaceElement(bar, vanilla -> (graphics, delta) -> {
                var screen = Minecraft.getInstance().gui.screen();
                if (!(screen instanceof VeiledScreen) && !(screen instanceof InventoryOpeningScreen)) vanilla.extractRenderState(graphics, delta);
            });
    }

    private static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        net.methanium.veiled.client.recap.ending.ClientMatchEndState.render(graphics);
        // The seating table fills this space and draws the same status in its corner.
        if (Minecraft.getInstance().gui.screen() instanceof VeiledScreen) return;
        PlayerGameView view = ClientGameState.view();
        if (net.methanium.veiled.client.session.ClientMatchLifecycleState.returningToLobby()) {
            renderLabel(graphics, Component.translatable("hud.veiled.returning_to_lobby"));
        } else if (view != null) renderTimer(graphics, view);
        if (view != null && view.phase() == MatchPhase.NIGHT_SELECTION) {
            long remaining = net.methanium.veiled.client.session.ClientNightInput.from(view).total();
            if (remaining > 0) {
                var label = Component.translatable("hud.veiled.decisions_remaining", remaining);
                var font = Minecraft.getInstance().font;
                graphics.text(font, label, (graphics.guiWidth() - font.width(label)) / 2, 26, 0xFFFFFFAA, true);
            }
        }
        var observer = net.methanium.veiled.client.session.ClientAudienceState.view();
        if (observer != null) {
            var match = observer.match();
            var phase = match.phase() == MatchPhase.GAME_END && match.ticksRemaining() < 0 && match.result() != null
                ? Component.translatable("result.veiled.preparing")
                : net.methanium.veiled.client.observer.ObserverPhaseText.label(match);
            var label = Component.translatable(observer.mode() == net.methanium.veiled.audience.ObserverMode.ADMIN
                ? "hud.veiled.observe.admin" : "hud.veiled.observe.title").append(" · ").append(phase);
            long remaining = net.methanium.veiled.client.session.ClientAudienceState.remainingTicks();
            if (remaining >= 0 && net.methanium.veiled.client.observer.ObserverDisplayPolicy.showPhaseCountdown(observer.match()))
                label.append("  " + formatTicks(remaining));
            renderText(graphics, label);
        }
        var client = Minecraft.getInstance();
        if (observer == null && view == null && client.player != null && client.gui.screen() == null
                && !ClientMatchLifecycleState.returningToLobby()) {
            var room = net.methanium.veiled.client.setup.ClientRoomState.view();
            var player = client.player.getUUID();
            if (net.methanium.veiled.client.screen.setup.room.LobbyStatusPresenter.available(room, player)) {
                var status = net.methanium.veiled.client.screen.setup.room.LobbyStatusPresenter.compact(room, player);
                if (status != null) renderText(graphics, status);
            }
        }
        if (Minecraft.getInstance().gui.screen() == null) VeiledNotificationRenderer.render(graphics);
        renderThrowCharge(graphics);
    }

    /** Phase and the current message, for the seating table's upper right corner. The table itself lists the open choices. */
    public static void renderTableStatus(GuiGraphicsExtractor graphics, PlayerGameView view, boolean messageOnTable) {
        renderTimer(graphics, view);
        var font = Minecraft.getInstance().font;
        int y = 24;
        if (messageOnTable && !view.paused() || ClientUiState.tableMessage() == null) return;
        for (var line : font.split(ClientUiState.tableMessage(), Math.max(60, graphics.guiWidth() / 4))) {
            graphics.text(font, line, graphics.guiWidth() - font.width(line) - 8, y, 0xFFFFFFFF, true);
            y += font.lineHeight + 1;
        }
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
        boolean answerable = view.prompts().stream().anyMatch(prompt ->
            prompt.ownerId().equals(view.selfId()) && prompt.canAnswer());
        switch (NightHudPresentation.mode(view.phase(), view.progress().state(), answerable)) {
            case FAILURE -> {
                renderLabel(graphics, Component.translatable("hud.veiled.resolution.failed", view.progress().incidentId().toString()));
                return;
            }
            case PRIVATE_INPUT -> {
                renderPrivateInputTimer(graphics, view);
                return;
            }
            case PROCESSING -> {
                renderLabel(graphics, Component.translatable("hud.veiled.resolution.processing"));
                return;
            }
            case NIGHT, PHASE -> { }
        }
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

    private record TimedPrompt(PendingPromptView prompt, long remaining) {}

    private static void renderPrivateInputTimer(GuiGraphicsExtractor graphics, PlayerGameView view) {
        var next = view.prompts().stream()
            .filter(prompt -> prompt.ownerId().equals(view.selfId()) && prompt.canAnswer())
            .map(prompt -> new TimedPrompt(prompt, ClientUiState.promptRemainingTicks(prompt.promptId())))
            .filter(value -> value.remaining() >= 0)
            .min(Comparator.comparingLong(TimedPrompt::remaining));
        renderLabel(graphics, next.<Component>map(value -> Component.translatable("hud.veiled.choice.remaining",
            Component.translatable(value.prompt().abilityName()), formatTicks(value.remaining())))
            .orElseGet(() -> Component.translatable("hud.veiled.resolution.waiting_for_you")));
    }

    private static void renderLabel(GuiGraphicsExtractor graphics, Component label) {
        renderText(graphics, label);
    }

    private static void renderText(GuiGraphicsExtractor graphics, Component text) {
        Minecraft minecraft = Minecraft.getInstance();
        int textWidth = minecraft.font.width(text);
        int x = minecraft.gui.screen() instanceof VeiledScreen ? graphics.guiWidth() - textWidth - 8 : (graphics.guiWidth() - textWidth) / 2;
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
        if (view.phase() == MatchPhase.GAME_END && view.ticksRemaining() < 0 && view.result() != null)
            return Component.translatable("result.veiled.preparing");
        return net.methanium.veiled.client.presentation.MatchPhaseText.text(view.phase(), view.meeting().state());
    }

    private static String formatTicks(long ticks) {
        long seconds = Math.ceilDiv(ticks, TICKS_PER_SECOND);
        return "%d:%02d".formatted(seconds / 60, seconds % 60);
    }
}
