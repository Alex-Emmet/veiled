package net.methanium.veiled.client.panorama;

import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import java.util.UUID;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.minecraft.client.Minecraft;

public final class ClientPanoramaPresentation {
    private static final PanoramaPresentation room = new PanoramaPresentation();
    private static UUID epoch;
    private ClientPanoramaPresentation() {}
    public static void advanceFrame(Minecraft client, PanoramaFrameClock.Stamp stamp) {
        var view = ClientRoomState.view();
        if (view != null && !view.roomEpoch().equals(epoch)) { room.close(); epoch = view.roomEpoch(); }
        var screen = client.gui.screen();
        boolean visible = client.getWindow().isFocused() && !client.getWindow().isIconified() && client.gui.overlay() == null;
        room.advance(stamp, ClientPanoramas.roomReference(), client.options.panoramaSpeed().get(),
            visible && RoomNavigation.required() && !(screen instanceof PanoramaPreviewScreen));
        if (screen instanceof PanoramaPreviewScreen preview) preview.advance(stamp, visible);
    }
    public static PanoramaPresentation.Snapshot room() { return room.snapshot(0, 0); }
    public static boolean replacing() {
        var snapshot=room.snapshot(0,0);
        return snapshot.veilAlpha()>0 || !java.util.Objects.equals(snapshot.reference(),ClientPanoramas.roomReference());
    }
    public static void reload() {
        room.reload();
        if(Minecraft.getInstance().gui.screen() instanceof PanoramaPreviewScreen preview)preview.reload();
    }
    public static void disconnect() { room.close(); epoch = null; }
}
