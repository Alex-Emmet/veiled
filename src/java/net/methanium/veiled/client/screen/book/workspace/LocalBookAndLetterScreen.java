package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.book.screen.BookPanelScreen;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.session.ClientGameState;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.entity.player.Player;

public final class LocalBookAndLetterScreen extends BookPanelScreen {
    private final Screen back;

    public LocalBookAndLetterScreen(Player player, Screen back) { this(player, back, null); }
    public LocalBookAndLetterScreen(Player player, Screen back, LetterKind initialLetter) {
        this(player, back, initialLetter, false);
    }
    private LocalBookAndLetterScreen(Player player, Screen back, LetterKind initialLetter, boolean waitingRoom) {
        super(player::getMainArm, waitingRoom ? () -> null : ClientGameState::view, initialLetter, null);
        this.back = back;
    }
    public static LocalBookAndLetterScreen waitingRoom(Player player, Screen back) {
        return new LocalBookAndLetterScreen(player, back, null, true);
    }
    @Override public void onClose() { minecraft.gui.setScreen(back); }
}
