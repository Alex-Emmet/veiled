package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.screen.*;

import java.util.Set;
import net.methanium.veiled.client.session.UiDomain;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

abstract class LetterSubScreen extends VeiledSubScreen {
    protected LetterSubScreen(Screen back, Component title) { super(back, title); }
    @Override public final void refreshFromView(Set<UiDomain> changes) {
        if (changes.contains(UiDomain.LETTERS) || changes.contains(UiDomain.REFERENCE)
                || changes.contains(UiDomain.CONTEXT)) refreshFromView();
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if (VeiledKeyMappings.matchesBookAndLetter(event)) { goBack(); return true; }
        return super.keyPressed(event);
    }
}
