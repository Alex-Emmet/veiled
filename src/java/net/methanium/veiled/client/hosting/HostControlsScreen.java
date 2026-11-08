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
    private boolean deciding;
    private String result;
    private boolean locked;
    private Button regenerate;
    private boolean rememberFailed;
    public HostControlsScreen(Screen parent,HostController host) { super(Component.translatable("hosting.veiled.controls")); this.parent=parent; this.host=host; }
    @Override public boolean isPauseScreen() { return false; }
    @Override protected void init() {
        locked=host.locked();
        rememberFailed=HostedAdmissions.rememberingFailed(host.server());
        int x=Math.max(8,width/2-150),w=Math.min(300,width-16);
        var code=host.code();
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.host.copy_code"),ignored -> {
            if (host.code()!=null) minecraft.keyboardHandler.setClipboard(host.code().value());
        }).bounds(x,56,(w-4)/2,20).build()).active=code!=null;
        regenerate=addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.regenerate"),ignored -> host.regenerate()).bounds(x+(w+4)/2,56,(w-4)/2,20).build());
        regenerate.active=host.canRegenerate();
        if (rememberFailed) addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.retry_remember"),ignored -> {
            deciding=true; result="hosting.veiled.decision_pending"; rebuildWidgets();
            HostedAdmissions.retryRemembering(host.server()).whenComplete((outcome,failure) -> minecraft.execute(() -> decisionFinished(outcome,failure)));
        }).bounds(x,102,w,20).build()).active=!deciding;
        addRenderableWidget(Button.builder(Component.translatable(host.locked()?"hosting.veiled.unlock":"hosting.veiled.lock"),ignored -> { host.lock(!host.locked()); rebuildWidgets(); })
            .bounds(x,80,w,20).build());
        int rows=Math.max(1,(height-(rememberFailed?222:202))/48);
        page=Math.min(page,Math.max(0,(pending.size()-1)/rows));
        int start=page*rows;
        for (int i=start;i<Math.min(pending.size(),start+rows);i++) {
            var request=pending.get(i); int y=(rememberFailed?128:108)+(i-start)*48;
            addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.approve_once",request.name()),ignored -> decide(request,HostedAdmissions.Decision.APPROVE_FOR_ROOM))
                .bounds(x,y,w,20).build()).active=!deciding&&!locked;
            addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.approve_remember"),ignored -> decide(request,HostedAdmissions.Decision.APPROVE_AND_REMEMBER))
                .bounds(x,y+22,w-64,20).build()).active=!deciding&&!locked;
            addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.reject"),ignored -> decide(request,HostedAdmissions.Decision.REJECT))
                .bounds(x+w-60,y+22,60,20).build()).active=!deciding;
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
        regenerate.active=host.canRegenerate();
        var next=HostedAdmissions.pending(host.server());
        if (!next.equals(pending) || locked!=host.locked() || rememberFailed!=HostedAdmissions.rememberingFailed(host.server())) { pending=next; rebuildWidgets(); }
    }
    private void decide(HostedAdmissions.Pending request,HostedAdmissions.Decision decision) {
        if (deciding) return;
        deciding=true; result="hosting.veiled.decision_pending"; rebuildWidgets();
        HostedAdmissions.decide(host.server(),request.id(),decision).whenComplete((outcome,failure) -> minecraft.execute(() -> {
            decisionFinished(outcome,failure);
        }));
    }
    private void decisionFinished(HostedAdmissions.DecisionResult outcome,Throwable failure) {
        deciding=false;
        if (outcome==HostedAdmissions.DecisionResult.REMEMBER_FAILED) rememberFailed=true;
        else if (outcome==HostedAdmissions.DecisionResult.REMEMBERED) rememberFailed=false;
        result=failure==null?"hosting.veiled.decision."+outcome.name().toLowerCase(Locale.ROOT):"hosting.veiled.admission_failed";
        rebuildWidgets();
    }
    @Override public void onClose() { minecraft.gui.setScreen(parent); }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics,int mouseX,int mouseY,float delta) {
        super.extractRenderState(graphics,mouseX,mouseY,delta);
        graphics.centeredText(font,title,width/2,12,0xFFFFFFFF);
        String status=result!=null?result:host.error()!=null?host.error():locked?"hosting.veiled.unlock_to_approve":null;
        if (status!=null) graphics.centeredText(font,Component.translatable(status),width/2,height-88,0xFFFFFF77);
        var code=host.code();
        graphics.centeredText(font,code==null?Component.translatable(host.lanReady()?"screen.veiled.host.lan_ready":"hosting.veiled.relay_failed"):
            Component.literal(code.value()),width/2,32,0xFFFFFFFF);
    }
}
