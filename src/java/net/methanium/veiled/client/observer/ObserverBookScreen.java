package net.methanium.veiled.client.observer;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.client.screen.book.reference.BookReferenceContext;
import net.methanium.veiled.client.screen.book.screen.BookPanelScreen;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

public final class ObserverBookScreen extends BookPanelScreen {
    private final Screen back;
    private final UUID matchId;
    private final UUID roomEpoch;
    private final UUID association;

    public ObserverBookScreen(Screen back, UUID matchId) {
        super(() -> Minecraft.getInstance().player.getMainArm(), () -> null, null,
            new BookReferenceContext(() -> matchId, true));
        this.back = back;
        this.matchId = Objects.requireNonNull(matchId);
        ObserverReferenceNavigation.register(this, null);
        ObserverReferenceNavigation.child(back, this);
        roomEpoch = ClientRoomState.view() == null ? null : ClientRoomState.view().roomEpoch();
        association = ClientAudienceState.observerSessionId();
    }
    private boolean authorized() {
        return association != null && Objects.equals(association, ClientAudienceState.observerSessionId())
            && matchId.equals(ClientAudienceState.matchId()) && ClientAudienceState.inObservedMatch()
            && ClientRoomState.view() != null && Objects.equals(roomEpoch, ClientRoomState.view().roomEpoch());
    }
    @Override public void tick() {
        if (!authorized()) { minecraft.gui.setScreen(null); return; }
        super.tick();
    }
    @Override public void onClose() { minecraft.gui.setScreen(authorized() ? back : null); }
}
