package net.methanium.veiled.client.hud;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.methanium.veiled.client.screen.VeiledErrorScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class VeiledScreenNotifications {
    private VeiledScreenNotifications() {}

    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            // Fabric recreates per-screen events on resize. Local editor rebuilds only clear widgets.
            if (screen instanceof VeiledErrorScreen) return;
            final Button[] controls = new Button[2];
            final long[] shown = {0};
            if (screen instanceof net.methanium.veiled.client.screen.book.workspace.LocalBookAndLetterScreen
                    || screen instanceof net.methanium.veiled.client.screen.book.workspace.BookAndLetterScreen<?>
                    || screen instanceof net.methanium.veiled.client.screen.cartography.viewer.MapViewerScreen) {
                ScreenMouseEvents.allowMouseClick(screen).register((current, event) -> {
                    for (var button : controls) {
                        if (button != null && button.mouseClicked(event, false)) return false;
                    }
                    return true;
                });
            }
            ScreenEvents.afterExtract(screen).register((current, graphics, mouseX, mouseY, tickProgress) -> {
                if (client.gui.screen() != current) return;
                VeiledNotificationRenderer.render(graphics);
                var notice = ClientUiState.lastError();
                if (notice == null) {
                    for (var button : controls) if (button != null) { button.visible = false; button.active = false; }
                    shown[0] = 0;
                    return;
                }
                int panelWidth = Math.max(1, Math.min(460, current.width - 16));
                int left = (current.width - panelWidth) / 2;
                var lines = VeiledErrorRenderer.lines(client.font, notice, Math.max(1, panelWidth - 16));
                int titleLines = Math.min(lines.size(), Math.max(1, (current.height / 2 - 48) / client.font.lineHeight));
                int bottom = Math.min(current.height - 8, 16 + titleLines * client.font.lineHeight + 42);
                if (shown[0] != notice.id()) {
                    for (var button : controls) if (button != null) Screens.getWidgets(current).remove(button);
                    long id = notice.id();
                    controls[0] = Button.builder(Component.translatable("hud.veiled.notification.open"),
                        ignored -> client.gui.setScreen(new VeiledErrorScreen(current))).bounds(left + 8, bottom - 24, panelWidth / 2 - 12, 20).build();
                    controls[1] = VeiledErrorRenderer.dismissButton(id, left + panelWidth / 2 + 4, bottom - 24,
                        Math.max(1, panelWidth / 2 - 12), () -> {});
                    shown[0] = id;
                }
                for (int i = 0; i < controls.length; i++) {
                    var button = controls[i];
                    button.setX(left + (i == 0 ? 8 : panelWidth / 2 + 4));
                    button.setY(bottom - 24);
                    button.setWidth(Math.max(1, panelWidth / 2 - 12));
                    button.visible = true; button.active = true;
                    if (!Screens.getWidgets(current).contains(button)) Screens.getWidgets(current).add(0, button);
                }
                graphics.nextStratum();
                graphics.fill(left, 8, left + panelWidth, bottom, 0xF0501616);
                for (int i = 0; i < titleLines; i++) graphics.text(client.font, lines.get(i), left + 8,
                    12 + i * client.font.lineHeight, 0xFFFFFFFF, true);
                graphics.text(client.font, Component.translatable("hud.veiled.notification.position",
                    ClientUiState.errorCount(), ClientUiState.errorCount()), left + 8, bottom - 36, 0xFFFFAAAA, false);
                for (var button : controls) button.extractRenderState(graphics, mouseX, mouseY, tickProgress);
            });
        });
    }
}
