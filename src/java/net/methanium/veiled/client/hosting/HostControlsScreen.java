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
    private int scroll, bodyTop, bodyBottom, bodyHeight, statusTop, menuHeight, menuScroll;
    private final List<Integer> rowStarts=new ArrayList<>();
    private List<net.minecraft.util.FormattedCharSequence> statusLines=List.of();
    private String displayedStatus;
    private boolean deciding;
    private String result;
    private boolean locked;
    private Button regenerate;
    private boolean rememberFailed;
    private final HostInvitePanel invite;
    public HostControlsScreen(Screen parent,HostController host) {
        super(Component.translatable("hosting.veiled.controls"));
        this.parent=parent; this.host=host; invite=new HostInvitePanel(host);
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override protected void init() {
        locked=host.locked();
        rememberFailed=HostedAdmissions.rememberingFailed(host.server());
        int x=Math.max(8,width/2-150),w=Math.min(300,width-16);
        displayedStatus=statusKey();
        statusLines=displayedStatus==null?List.of():font.split(Component.translatable(displayedStatus),w);
        int statusHeight=statusLines.size()*(font.lineHeight+1);
        int panelTop=12+font.lineHeight+4;
        menuHeight=Math.max(height,panelTop+HostInvitePanel.COMPACT_HEIGHT+4+24+4+statusHeight+4+70);
        menuScroll=Math.clamp(menuScroll,0,menuHeight-height);
        statusTop=menuHeight-74-statusHeight;
        int controlsHeight=48+(rememberFailed?24:0)+pending.size()*48;
        int budget=statusTop-8-panelTop-Math.max(24,Math.min(controlsHeight,90));
        if (budget<HostInvitePanel.COMPACT_HEIGHT) budget=statusTop-8-panelTop-24;
        int panelHeight=invite.measure(font,w,budget);
        invite.init(font,x,panelTop,this::addRenderableWidget);
        bodyTop=panelTop+panelHeight+4;
        bodyBottom=statusTop-4;
        bodyHeight=controlsHeight;
        scroll=Math.clamp(scroll,0,Math.max(0,bodyHeight-(bodyBottom-bodyTop)));
        rowStarts.clear();
        int y=bodyTop-scroll;
        regenerate=bodyButton(Component.translatable(regenerateKey()),x,y,w,() -> { if (host.internetDisconnected()) host.reconnectInternetSharing(); else host.regenerate(); });
        regenerate.active=host.canRegenerate() || host.canReconnect();
        y+=24;
        bodyButton(Component.translatable(host.locked()?"hosting.veiled.unlock":"hosting.veiled.lock"),x,y,w,() -> {
            host.lock(!host.locked()); rebuildWidgets();
        });
        y+=24;
        if (rememberFailed) {
            bodyButton(Component.translatable("hosting.veiled.retry_remember"),x,y,w,() -> {
            deciding=true; result="hosting.veiled.decision_pending"; rebuildWidgets();
            HostedAdmissions.retryRemembering(host.server()).whenComplete((outcome,failure) -> minecraft.execute(() -> decisionFinished(outcome,failure)));
            }).active=!deciding;
            y+=24;
        }
        for (var request:pending) {
            bodyButton(Component.translatable("hosting.veiled.approve_once",request.name()),x,y,w,
                () -> decide(request,HostedAdmissions.Decision.APPROVE_FOR_ROOM)).active=!deciding&&!locked;
            bodyButton(Component.translatable("hosting.veiled.approve_remember"),x,y+22,w-64,
                () -> decide(request,HostedAdmissions.Decision.APPROVE_AND_REMEMBER)).active=!deciding&&!locked;
            bodyButton(Component.translatable("hosting.veiled.reject"),x+w-60,y+22,60,
                () -> decide(request,HostedAdmissions.Decision.REJECT)).active=!deciding;
            y+=48;
        }
        addRenderableWidget(Button.builder(Component.literal("↑"),ignored -> scrollBody(-24)).bounds(x,menuHeight-70,30,20).build()).active=scroll>0;
        addRenderableWidget(Button.builder(Component.literal("↓"),ignored -> scrollBody(24)).bounds(x+w-30,menuHeight-70,30,20).build()).active=scroll<bodyHeight-(bodyBottom-bodyTop);
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),ignored -> onClose()).bounds(x,menuHeight-44,(w-4)/2,20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.host.stop"),ignored -> minecraft.gui.setScreen(net.methanium.veiled.client.screen.setup.room.RoomNavigation.child(new ConfirmScreen(yes -> {
            if (yes) host.close(); else minecraft.gui.setScreen(this);
        },Component.translatable("screen.veiled.host.stop"),Component.translatable("hosting.veiled.stop_warning")))))
            .bounds(x+(w+4)/2,menuHeight-44,(w-4)/2,20).build());
    }
    private Button bodyButton(Component text,int x,int y,int w,Runnable action) {
        if (!rowStarts.contains(y+scroll-bodyTop)) rowStarts.add(y+scroll-bodyTop);
        var button=addRenderableWidget(Button.builder(text,ignored -> action.run()).bounds(x,y,w,20).build());
        button.visible=y>=bodyTop&&y+20<=bodyBottom;
        return button;
    }
    private String statusKey() { return result!=null?result:host.error()!=null?host.error():locked?"hosting.veiled.unlock_to_approve":null; }
    private String regenerateKey() { if (host.internetDisconnected()) return "hosting.veiled.reconnect_internet"; return host.inviteView().codeState()==HostController.CodeState.UNCONFIRMED
        ?"hosting.veiled.invite.retry_code":"hosting.veiled.regenerate"; }
    private void scrollBody(int amount) {
        int next=amount>0?rowStarts.stream().filter(y -> y>scroll).mapToInt(Integer::intValue).min().orElse(bodyHeight)
            :rowStarts.stream().filter(y -> y<scroll).mapToInt(Integer::intValue).max().orElse(0);
        scroll=Math.clamp(next,0,Math.max(0,bodyHeight-(bodyBottom-bodyTop)));
        rebuildWidgets();
    }
    @Override public void tick() {
        if (host.state()!=HostController.State.RUNNING || HostInvitePanel.forLocalOwner(invite)!=invite) { onClose(); return; }
        boolean resized=invite.tick(font);
        regenerate.active=host.canRegenerate() || host.canReconnect();
        regenerate.setMessage(Component.translatable(regenerateKey()));
        var summary = net.methanium.veiled.client.hosting.admission.HostAdmissionPresenter.current(host);
        var next = summary == null ? List.<HostedAdmissions.Pending>of() : summary.requests();
        if (resized || !Objects.equals(displayedStatus,statusKey()) || !next.equals(pending) || locked!=host.locked()
                || rememberFailed!=HostedAdmissions.rememberingFailed(host.server())) { pending=next; rebuildWidgets(); }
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
    @Override public void onClose() { net.methanium.veiled.client.screen.setup.room.RoomNavigation.back(parent); }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics,int mouseX,int mouseY,float delta) {
        graphics.enableScissor(0,0,width,height);
        graphics.pose().pushMatrix();
        graphics.pose().translate(0,-menuScroll);
        invite.extract(graphics,font);
        super.extractRenderState(graphics,mouseX,mouseY+menuScroll,delta);
        graphics.centeredText(font,title,width/2,12,0xFFFFFFFF);
        int y=statusTop;
        for (var line:statusLines) { graphics.text(font,line,Math.max(8,width/2-150),y,0xFFFFFF77,false); y+=font.lineHeight+1; }
        graphics.pose().popMatrix();
        graphics.disableScissor();
    }
    @Override public boolean mouseScrolled(double x,double y,double h,double v) {
        double localY = y + menuScroll;
        if (localY >= bodyTop && localY < bodyBottom) {
            int before = scroll;
            scrollBody(-(int) Math.signum(v) * 24);
            if (scroll != before) return true;
        }
        if (menuHeight > height) {
            int before = menuScroll;
            menuScroll = Math.clamp(menuScroll - (int) Math.signum(v) * 24, 0, menuHeight - height);
            if (menuScroll != before) return true;
        }
        return super.mouseScrolled(x,y,h,v);
    }
    @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event,boolean doubleClick) {
        return super.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(event.x(),event.y()+menuScroll,event.buttonInfo()),doubleClick);
    }
    @Override public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
        return super.mouseReleased(new net.minecraft.client.input.MouseButtonEvent(event.x(),event.y()+menuScroll,event.buttonInfo()));
    }
    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (menuHeight>height && (event.key()==com.mojang.blaze3d.platform.InputConstants.KEY_PAGEUP
                || event.key()==com.mojang.blaze3d.platform.InputConstants.KEY_PAGEDOWN)) {
            menuScroll=Math.clamp(menuScroll+(event.key()==com.mojang.blaze3d.platform.InputConstants.KEY_PAGEUP?-height:height),0,menuHeight-height);
            return true;
        }
        boolean handled=super.keyPressed(event);
        if (handled && getFocused() instanceof net.minecraft.client.gui.components.AbstractWidget widget) {
            if(widget.getY()<menuScroll)menuScroll=Math.max(0,widget.getY());
            else if(widget.getBottom()>menuScroll+height)menuScroll=Math.min(menuHeight-height,widget.getBottom()-height);
        }
        return handled;
    }
}
