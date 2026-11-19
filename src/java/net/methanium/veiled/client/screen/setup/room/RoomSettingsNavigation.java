package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.setup.ClientRoomState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.options.SoundOptionsScreen;
import net.minecraft.client.gui.screens.options.AccessibilityOptionsScreen;
import net.minecraft.client.gui.screens.options.controls.ControlsScreen;
import net.methanium.veiled.client.onboarding.OnboardingSettingsScreen;

final class RoomSettingsNavigation {
    enum Destination { SOUNDS, ACCESSIBILITY, CONTROLS, TUTORIAL }
    private RoomSettingsNavigation() {}

    private static boolean current(PrivateRoomScreen root) {
        return RoomNavigation.required() && ClientRoomState.view() != null && RoomNavigation.root() == root;
    }
    static void open(PrivateRoomScreen root, Destination destination) {
        if (!current(root)) return;
        var client = Minecraft.getInstance();
        Screen child = switch (destination) {
            case SOUNDS -> new SoundOptionsScreen(root, client.options);
            case ACCESSIBILITY -> new AccessibilityOptionsScreen(root, client.options);
            case CONTROLS -> new ControlsScreen(root, client.options);
            case TUTORIAL -> new OnboardingSettingsScreen(root);
        };
        client.gui.setScreen(RoomNavigation.roomChild(root, child));
    }
    static void chat(PrivateRoomScreen root) {
        if (current(root)) Minecraft.getInstance().gui.setScreen(RoomNavigation.roomChild(root, new ChatScreen("", false)));
    }
}
