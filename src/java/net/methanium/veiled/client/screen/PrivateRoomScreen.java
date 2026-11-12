package net.methanium.veiled.client.screen;

import net.methanium.veiled.client.*;
import net.methanium.veiled.voice.ClientVoiceStatusBridge;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

public final class PrivateRoomScreen extends Screen implements VeiledScreenInputPolicy, LiveVeiledScreen {
    private final BookAndLettersPanel book = new BookAndLettersPanel(this,
        () -> minecraft.options.mainHand().get(), () -> null, null);
    private boolean maps;
    private final PublishedCartographyBrowser catalogue = new PublishedCartographyBrowser(this);
    private net.methanium.veiled.network.view.SetupCapabilities capabilities;
    private Button admissions;
    private net.methanium.veiled.client.voice.RoomVoiceFooter voiceFooter;
    public PrivateRoomScreen() { super(Component.translatable("screen.veiled.private_room")); }
    public net.methanium.veiled.debug.client.DiagnosticWorkload workload() {
        return maps ? net.methanium.veiled.debug.client.DiagnosticWorkload.MAP_CATALOGUE
            : book.lettersVisible() ? net.methanium.veiled.debug.client.DiagnosticWorkload.LETTERS
            : net.methanium.veiled.debug.client.DiagnosticWorkload.ROLE_BOOK;
    }
    void showBook() { if (maps) catalogue.leave(); maps = false; if (width > 0) rebuildWidgets(); }
    public void showMaps() { maps = true; if (width > 0) rebuildWidgets(); }
    void openTerm(String id) { showBook(); book.openTerm(id); }
    void showResult() { net.methanium.veiled.client.recap.ClientMatchRecapStore.openLast(); }
    @Override protected void init() {
        var room = ClientRoomState.view();
        capabilities = room == null ? null : room.capabilities();
        book.inputBottom(height - 92); catalogue.inputBottom(height - 92);
        if (!maps) { book.init(width, height); addWidget(book); }
        else { catalogue.init(width, height); addWidget(catalogue); }
        int count = capabilities != null && capabilities.editSetup() ? 5 : 4;
        int w = Math.max(1, Math.min(150, (width - 8) / count)); int x = (width - w * count) / 2, y = height - 24;
        button("screen.veiled.room.book", x, y, w, this::showBook); x += w;
        button("screen.veiled.room.maps", x, y, w, this::showMaps); x += w;
        button("screen.veiled.room.presence", x, y, w, () -> minecraft.gui.setScreen(RoomNavigation.child(new RoomPresenceScreen(this)))); x += w;
        if (capabilities != null && capabilities.editSetup()) {
            button("screen.veiled.room.setup", x, y, w, () -> minecraft.gui.setScreen(RoomNavigation.child(new SetupDashboardScreen()))); x += w;
        }
        button("screen.veiled.room.options", x, y, w, this::onClose);
        var host=net.methanium.veiled.client.hosting.PrivateHosting.host();
        if (host!=null && host.state()==net.methanium.veiled.client.hosting.HostController.State.RUNNING) {
            admissions=addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.controls"),ignored ->
                minecraft.gui.setScreen(RoomNavigation.child(new net.methanium.veiled.client.hosting.HostControlsScreen(this,host))))
                .bounds(Math.max(8,width-208),height-46,200,20).build());
        } else admissions=null;
        voiceFooter=net.methanium.veiled.client.voice.RoomVoiceFooter.add(this,width,height-88,this::addRenderableWidget);
    }
    private void button(String key, int x, int y, int width, Runnable action) {
        addRenderableWidget(Button.builder(Component.translatable(key), ignored -> action.run()).bounds(x, y, width, 20).build());
    }
    @Override public void tick() {
        if(voiceFooter!=null)voiceFooter.tick();
        var room = ClientRoomState.view();
        if (room != null && !room.capabilities().equals(capabilities)) rebuildWidgets();
        var host=net.methanium.veiled.client.hosting.PrivateHosting.host();
        if (admissions!=null && host!=null && host.server()!=null) {
            int count=net.methanium.veiled.server.hosting.HostedAdmissions.pending(host.server()).size();
            admissions.setMessage(Component.translatable(count==0?"hosting.veiled.controls":"hosting.veiled.pending_requests",count));
        }
        if (!maps) book.tick();
        else catalogue.tick();
    }
    @Override public void extractBackground(GuiGraphicsExtractor g, int x, int y, float delta) {
        g.fill(0,0,width,height,0x50000000);
        if (!maps) book.extractBackground(g, x, y, delta);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        if (!maps) book.extractRenderState(g, x, y, delta);
        else catalogue.extractRenderState(g, x, y, delta);
        if(net.methanium.veiled.client.hosting.ClientHostedMapProgress.active()){
            g.fill(0,0,width,20,0xB0000000);g.text(font,net.methanium.veiled.client.hosting.ClientHostedMapProgress.label(),8,6,0xFFFFFFFF,false);
        }
        g.fill(0, height - 92, width, height, 0xFF161B22);
        var host=net.methanium.veiled.client.hosting.PrivateHosting.host();
        if (host!=null && host.internetDisconnected()) g.text(font,Component.translatable("hosting.veiled.sharing_disconnected"),8,height-60,0xFFFF7777,false);
        else {
            var room=ClientRoomState.view();
            if(room!=null && !room.startStatus().reasonKeys().isEmpty())g.text(font,
                Component.translatable(room.startStatus().reasonKeys().getFirst()),8,height-60,0xFFCCCCCC,false);
        }
        var voice = ClientVoiceStatusBridge.local();
        g.text(font, Component.translatable("screen.veiled.room.voice." + (!voice.connected() ? "disconnected"
            : voice.disabled() ? "disabled" : voice.muted() ? "muted" : voice.talking() ? "talking" : "connected")), 8, height - 43, 0xFFFFFFFF, false);
        super.extractRenderState(g, x, y, delta);
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) { onClose(); return true; }
        return super.keyPressed(event);
    }
    @Override public void onClose() { minecraft.gui.setScreen(RoomNavigation.child(new RoomOptionsScreen(this))); }
    @Override public boolean shouldCloseOnEsc() { return false; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void refreshFromView() { book.refreshFromView(); }
    @Override public void removed() { if (maps) catalogue.leave(); book.removed(); super.removed(); }
}
