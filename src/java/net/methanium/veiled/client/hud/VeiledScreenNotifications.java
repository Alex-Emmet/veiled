package net.methanium.veiled.client.hud;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

public final class VeiledScreenNotifications {
    private VeiledScreenNotifications() {}

    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            var dismiss = Button.builder(Component.translatable("hud.veiled.notification.dismiss"),
                ignored -> ClientUiState.dismissError())
                .bounds(Math.max(8, width - 168), 8, Math.min(160, width - 16), 20).build();
            dismiss.visible = ClientUiState.lastError() != null;
            Screens.getWidgets(screen).add(dismiss);
            ScreenEvents.afterExtract(screen).register((current, graphics, mouseX, mouseY, tickProgress) -> {
                if (client.gui.screen() != current) return;
                if (!Screens.getWidgets(current).contains(dismiss)) Screens.getWidgets(current).add(dismiss);
                dismiss.setX(Math.max(8, current.width - 168));
                dismiss.visible = ClientUiState.lastError() != null;
                dismiss.active = dismiss.visible;
                graphics.nextStratum();
                VeiledNotificationRenderer.render(graphics);
            });
        });
    }
}
