package net.methanium.veiled.client.screen;

import net.methanium.veiled.client.*;
import net.methanium.veiled.client.hosting.HostInvitePanel;
import net.methanium.veiled.client.hosting.PrivateHosting;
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
    private HostInvitePanel invite;
    private int menuHeight, menuScroll, bodyInset, bodyBottom;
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
        invite = HostInvitePanel.forLocalOwner(invite);
        bodyInset = net.methanium.veiled.client.hosting.ClientHostedMapProgress.active() ? 20 : 0;
        menuHeight = Math.max(height, 120 + bodyInset + 92 + (invite == null ? 0 : HostInvitePanel.COMPACT_HEIGHT));
        menuScroll = Math.clamp(menuScroll, 0, menuHeight - height);
        var room = ClientRoomState.view();
        capabilities = room == null ? null : room.capabilities();
        int footerTop = menuHeight - 92;
        int inviteHeight = invite == null ? 0 : invite.measure(font, width, footerTop - 120 - bodyInset);
        bodyBottom = footerTop - inviteHeight;
        int contentHeight = bodyBottom - bodyInset;
        book.inputBottom(contentHeight);
        catalogue.inputBottom(contentHeight);
        if (!maps) { book.initInBody(width, contentHeight); addWidget(book); }
        else { catalogue.initInBody(width, contentHeight); addWidget(catalogue); }
        if (invite != null) invite.init(font, 0, bodyBottom, this::addRenderableWidget);
        int count = capabilities != null && capabilities.editSetup() ? 5 : 4;
        int w = Math.max(1, Math.min(150, (width - 8) / count)); int x = (width - w * count) / 2, y = menuHeight - 24;
        button("screen.veiled.room.book", x, y, w, this::showBook); x += w;
        button("screen.veiled.room.maps", x, y, w, this::showMaps); x += w;
        button("screen.veiled.room.presence", x, y, w, () -> minecraft.gui.setScreen(RoomNavigation.child(new RoomPresenceScreen(this)))); x += w;
        if (capabilities != null && capabilities.editSetup()) {
            button("screen.veiled.room.setup", x, y, w, () -> minecraft.gui.setScreen(RoomNavigation.child(new SetupDashboardScreen()))); x += w;
        }
        button("screen.veiled.room.options", x, y, w, this::onClose);
        var host=net.methanium.veiled.client.hosting.PrivateHosting.host();
        if (invite != null) {
            admissions=addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.controls"),ignored ->
                PrivateHosting.openControls(this))
                .bounds(width / 2,menuHeight-46,Math.min(200,width / 2 - 8),20).build());
        } else admissions=null;
        voiceFooter=net.methanium.veiled.client.voice.RoomVoiceFooter.add(this,width,menuHeight-88,this::addRenderableWidget);
    }
    private void button(String key, int x, int y, int width, Runnable action) {
        addRenderableWidget(Button.builder(Component.translatable(key), ignored -> action.run()).bounds(x, y, width, 20).build());
    }
    @Override public void tick() {
        if(voiceFooter!=null)voiceFooter.tick();
        var room = ClientRoomState.view();
        var nextInvite = HostInvitePanel.forLocalOwner(invite);
        boolean rebuild = nextInvite != invite;
        invite = nextInvite;
        if (!rebuild && invite != null && invite.tick(font)) rebuild = true;
        if (rebuild || room != null && !room.capabilities().equals(capabilities)
                || (bodyInset != 0) != net.methanium.veiled.client.hosting.ClientHostedMapProgress.active()) rebuildWidgets();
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
        g.pose().pushMatrix();
        g.pose().translate(0, bodyInset - menuScroll);
        if (!maps) book.extractBackground(g, x, y + menuScroll - bodyInset, delta);
        g.pose().popMatrix();
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        g.enableScissor(0, 0, width, height);
        g.pose().pushMatrix();
        g.pose().translate(0, -menuScroll);
        y += menuScroll;
        g.pose().pushMatrix();
        g.pose().translate(0, bodyInset);
        if (!maps) book.extractRenderState(g, x, y - bodyInset, delta);
        else catalogue.extractRenderState(g, x, y - bodyInset, delta);
        g.pose().popMatrix();
        if(net.methanium.veiled.client.hosting.ClientHostedMapProgress.active()){
            g.fill(0,0,width,20,0xB0000000);g.text(font,net.methanium.veiled.client.hosting.ClientHostedMapProgress.label(),8,6,0xFFFFFFFF,false);
        }
        g.fill(0, menuHeight - 92, width, menuHeight, 0xFF161B22);
        var host=net.methanium.veiled.client.hosting.PrivateHosting.host();
        if (host!=null && host.internetDisconnected()) g.text(font,Component.translatable("hosting.veiled.sharing_disconnected"),8,menuHeight-60,0xFFFF7777,false);
        else {
            var room=ClientRoomState.view();
            if(room!=null && !room.startStatus().reasonKeys().isEmpty())g.text(font,
                Component.translatable(room.startStatus().reasonKeys().getFirst()),8,menuHeight-60,0xFFCCCCCC,false);
        }
        var voice = ClientVoiceStatusBridge.local();
        var voiceText = Component.translatable("screen.veiled.room.voice." + (!voice.connected() ? "disconnected"
            : voice.disabled() ? "disabled" : voice.muted() ? "muted" : voice.talking() ? "talking" : "connected"));
        g.enableScissor(0, menuHeight - 46, admissions == null ? width : width / 2 - 4, menuHeight - 26);
        g.text(font, voiceText, 8, menuHeight - 43, 0xFFFFFFFF, false);
        g.disableScissor();
        if (invite != null) invite.extract(g, font);
        super.extractRenderState(g, x, y, delta);
        g.pose().popMatrix();
        g.disableScissor();
    }
    @Override public boolean mouseScrolled(double x, double y, double h, double v) {
        if (menuHeight > height) {
            menuScroll = Math.clamp(menuScroll - (int) Math.signum(v) * 24, 0, menuHeight - height);
            return true;
        }
        if (y >= bodyInset && y < bodyBottom) return (maps ? catalogue : book).mouseScrolled(x, y - bodyInset, h, v);
        return super.mouseScrolled(x, y, h, v);
    }
    @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        double y = event.y() + menuScroll;
        if (y >= bodyInset && y < bodyBottom) {
            var body = maps ? catalogue : book;
            setFocused(body);
            return body.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(event.x(), y - bodyInset, event.buttonInfo()), doubleClick);
        }
        return super.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(event.x(), event.y() + menuScroll, event.buttonInfo()), doubleClick);
    }
    @Override public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
        if (getFocused() == book || getFocused() == catalogue) return (maps ? catalogue : book).mouseReleased(
            new net.minecraft.client.input.MouseButtonEvent(event.x(), event.y() + menuScroll - bodyInset, event.buttonInfo()));
        return super.mouseReleased(new net.minecraft.client.input.MouseButtonEvent(event.x(), event.y() + menuScroll, event.buttonInfo()));
    }
    @Override public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double dx, double dy) {
        if (getFocused() == book || getFocused() == catalogue) return (maps ? catalogue : book).mouseDragged(
            new net.minecraft.client.input.MouseButtonEvent(event.x(), event.y() + menuScroll - bodyInset, event.buttonInfo()), dx, dy);
        return super.mouseDragged(new net.minecraft.client.input.MouseButtonEvent(event.x(), event.y() + menuScroll, event.buttonInfo()), dx, dy);
    }
    @Override public void mouseMoved(double x, double y) { super.mouseMoved(x, y + menuScroll); }
    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) { onClose(); return true; }
        if (menuHeight > height && (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_PAGEUP
                || event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_PAGEDOWN)) {
            menuScroll = Math.clamp(menuScroll + (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_PAGEUP ? -height : height), 0, menuHeight - height);
            return true;
        }
        boolean handled = super.keyPressed(event);
        if (handled && getFocused() instanceof net.minecraft.client.gui.components.AbstractWidget widget) {
            if (widget.getY() < menuScroll) menuScroll = Math.max(0, widget.getY());
            else if (widget.getBottom() > menuScroll + height) menuScroll = Math.min(menuHeight - height, widget.getBottom() - height);
        }
        return handled;
    }
    @Override public void onClose() { minecraft.gui.setScreen(RoomNavigation.child(new RoomOptionsScreen(this))); }
    @Override public boolean shouldCloseOnEsc() { return false; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void refreshFromView() { book.refreshFromView(); }
    @Override public void removed() { if (maps) catalogue.leave(); book.removed(); super.removed(); }
}
