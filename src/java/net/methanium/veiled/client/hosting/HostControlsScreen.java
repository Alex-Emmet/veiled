package net.methanium.veiled.client.hosting;

import java.util.*;
import net.methanium.veiled.server.hosting.HostedAdmissions;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.*;
import net.minecraft.network.chat.Component;

public final class HostControlsScreen extends Screen {
    private final Screen parent;
    private final HostController host;
    private List<HostedAdmissions.Pending> pending=List.of();
    private int page;
    public HostControlsScreen(Screen parent,HostController host) { super(Component.translatable("hosting.veiled.controls")); this.parent=parent; this.host=host; }
    @Override public boolean isPauseScreen() { return false; }
    @Override protected void init() {
        int x=Math.max(8,width/2-150),w=Math.min(300,width-16);
        var code=host.code();
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.host.copy_code"),ignored -> {
            if (host.code()!=null) minecraft.keyboardHandler.setClipboard(host.code().value());
        }).bounds(x,56,(w-4)/2,20).build()).active=code!=null;
        addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.regenerate"),ignored -> host.regenerate()).bounds(x+(w+4)/2,56,(w-4)/2,20).build()).active=code!=null;
        addRenderableWidget(Button.builder(Component.translatable(host.locked()?"hosting.veiled.unlock":"hosting.veiled.lock"),ignored -> { host.lock(!host.locked()); rebuildWidgets(); })
            .bounds(x,80,w,20).build());
        int rows=Math.max(1,(height-186)/24),start=page*rows;
        for (int i=start;i<Math.min(pending.size(),start+rows);i++) {
            var request=pending.get(i); int y=108+(i-start)*24;
            addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.approve",request.name()),ignored -> HostedAdmissions.decide(host.server(),request.id(),true))
                .bounds(x,y,w-54,20).build());
            addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.reject"),ignored -> HostedAdmissions.decide(host.server(),request.id(),false))
                .bounds(x+w-50,y,50,20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("<"),ignored -> { page--; rebuildWidgets(); }).bounds(x,height-70,30,20).build()).active=page>0;
        addRenderableWidget(Button.builder(Component.literal(">"),ignored -> { page++; rebuildWidgets(); }).bounds(x+w-30,height-70,30,20).build()).active=start+rows<pending.size();
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),ignored -> onClose()).bounds(x,height-44,(w-4)/2,20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.host.stop"),ignored -> minecraft.gui.setScreen(net.methanium.veiled.client.screen.RoomNavigation.child(new ConfirmScreen(yes -> {
            if (yes) host.close(); else minecraft.gui.setScreen(this);
        },Component.translatable("screen.veiled.host.stop"),Component.translatable("hosting.veiled.stop_warning")))))
            .bounds(x+(w+4)/2,height-44,(w-4)/2,20).build());
    }
    @Override public void tick() {
        if (host.state()!=HostController.State.RUNNING) { onClose(); return; }
        var next=HostedAdmissions.pending(host.server());
        if (!next.equals(pending)) { pending=next; page=0; rebuildWidgets(); }
    }
    @Override public void onClose() { minecraft.gui.setScreen(parent); }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics,int mouseX,int mouseY,float delta) {
        super.extractRenderState(graphics,mouseX,mouseY,delta);
        graphics.centeredText(font,title,width/2,12,0xFFFFFFFF);
        var code=host.code();
        graphics.centeredText(font,code==null?Component.translatable(host.lanReady()?"screen.veiled.host.lan_ready":"hosting.veiled.relay_failed"):
            Component.literal(code.value()),width/2,32,0xFFFFFFFF);
    }
}
