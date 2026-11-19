package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.hosting.PrivateHosting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class RoomOptionsScreen extends VeiledSubScreen {
    @Override public void refreshFromView() { rebuildWidgets(); }
    RoomOptionsScreen(Screen back) { super(back, Component.translatable("screen.veiled.room.options")); }
    @Override protected void init() {
        int w = Math.max(1, Math.min(280, width - 12)), x = (width - w) / 2, y = 26;
        var voice=addRenderableWidget(Button.builder(Component.translatable("screen.veiled.room.voice_controls"), ignored ->
            net.methanium.veiled.client.voice.SvcClientUiAdapter.open(this)).bounds(x, y, w, 20).build()); y += 24;
        voice.active=net.methanium.veiled.client.voice.SvcClientUiAdapter.supported();
        if(!voice.active)voice.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("screen.veiled.voice.unavailable")));
        addRenderableWidget(Button.builder(Component.translatable("onboarding.veiled.settings"), ignored -> minecraft.gui.setScreen(
            RoomNavigation.child(new net.methanium.veiled.client.onboarding.OnboardingSettingsScreen(this))))
            .bounds(x, y, w, 20).build()); y += 24;
        addRenderableWidget(Button.builder(Component.translatable("options.sounds"), ignored -> minecraft.gui.setScreen(
            RoomNavigation.child(new net.minecraft.client.gui.screens.options.SoundOptionsScreen(this, minecraft.options))))
            .bounds(x, y, w, 20).build()); y += 24;
        addRenderableWidget(Button.builder(Component.translatable("options.accessibility.title"), ignored -> minecraft.gui.setScreen(
            RoomNavigation.child(new net.minecraft.client.gui.screens.options.AccessibilityOptionsScreen(this, minecraft.options))))
            .bounds(x, y, w, 20).build()); y += 24;
        addRenderableWidget(Button.builder(Component.translatable("options.controls"), ignored -> minecraft.gui.setScreen(
            RoomNavigation.child(new net.minecraft.client.gui.screens.options.controls.ControlsScreen(this, minecraft.options))))
            .bounds(x, y, w, 20).build()); y += 24;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.room.chat"), ignored -> minecraft.gui.setScreen(
            RoomNavigation.child(new net.minecraft.client.gui.screens.ChatScreen("", false))))
            .bounds(x, y, w, 20).build()); y += 24;
        var room = ClientRoomState.view();
        if (room != null && room.capabilities().manageSharing() && PrivateHosting.host() != null) {
            addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.controls"), ignored ->
                PrivateHosting.openControls(this))
                .bounds(x, y, w, 20).build()); y += 24;
        }
        boolean owner = room != null && room.capabilities().manageSharing() && PrivateHosting.host() != null;
        var exitLabel = Component.translatable(owner ? "screen.veiled.room.stop_hosting" : "screen.veiled.room.exit");
        addRenderableWidget(Button.builder(exitLabel, ignored ->
            minecraft.gui.setScreen(RoomNavigation.child(new net.minecraft.client.gui.screens.ConfirmScreen(confirmed -> {
                    if (!confirmed) { minecraft.gui.setScreen(this); return; }
                    RoomNavigation.beginDisconnect();
                    if (room != null && room.capabilities().manageSharing() && PrivateHosting.host() != null) PrivateHosting.host().close();
                    else minecraft.disconnectFromWorld(Component.translatable("screen.veiled.room.exit"));
                }, exitLabel, Component.translatable(
                    room != null && room.capabilities().manageSharing() ? "screen.veiled.room.stop_confirm" : "screen.veiled.room.exit_confirm")))))
            .bounds(x, y, w, 20).build()); y += 24;
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> goBack()).bounds(x, y, w, 20).build());
    }
}
