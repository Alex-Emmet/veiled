package net.methanium.veiled.client.screen.setup.dashboard;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public abstract class SetupScreen extends VeiledSubScreen implements MatchSetupOwnedScreen, net.minecraft.client.gui.narration.NarratableEntry {
    protected boolean embedded;
    public final void embed() { embedded = true; }
    @Override public NarrationPriority narrationPriority() { return isFocused() ? NarrationPriority.FOCUSED : NarrationPriority.NONE; }
    @Override public void updateNarration(net.minecraft.client.gui.narration.NarrationElementOutput output) { updateNarrationState(output); }
    protected SetupScreen(Screen back, Component title) { super(back, title); RoomNavigation.child(back, this); }
    @Override public boolean isPauseScreen() { return false; }
}
