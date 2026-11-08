package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

abstract class SetupScreen extends VeiledSubScreen implements MatchSetupOwnedScreen {
    protected SetupScreen(Screen back, Component title) { super(back, title); RoomNavigation.child(this); }
    @Override public boolean isPauseScreen() { return false; }
}
