package net.methanium.veiled.client.screen.setup.roster;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.screen.setup.dashboard.SetupConfirmScreen;
import net.methanium.veiled.client.screen.setup.dashboard.SetupLayout;
import net.methanium.veiled.client.screen.setup.dashboard.SetupScreen;

import net.methanium.veiled.network.payload.setup.roster.RolePoolOperation;
import net.methanium.veiled.network.payload.setup.roster.RolePoolOperationPayload;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class RolePoolActionsScreen extends SetupScreen {
    RolePoolActionsScreen(Screen back) { super(back, Component.translatable("screen.veiled.setup.role_pool_actions")); }
    @Override public void refreshFromView() {}
    @Override protected void init() {
        int x = SetupLayout.left(width), w = SetupLayout.contentWidth(width);
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.roster_setup.enable_all"), ignored -> {
            net.methanium.veiled.client.setup.ClientSetupOperations.send(new RolePoolOperationPayload(RolePoolOperation.ENABLE_ALL)); goBack();
        }).bounds(x, 54, w, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.roster_setup.disable_all"), ignored ->
            minecraft.gui.setScreen(new SetupConfirmScreen(this, Component.translatable("screen.veiled.setup.disable_all_confirm"), () -> {
                net.methanium.veiled.client.setup.ClientSetupOperations.send(new RolePoolOperationPayload(RolePoolOperation.DISABLE_ALL)); goBack();
            }))).bounds(x, 80, w, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> goBack())
            .bounds(x, SetupLayout.footerY(height), w, 20).build());
    }
}
