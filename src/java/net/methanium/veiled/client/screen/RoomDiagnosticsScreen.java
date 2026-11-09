package net.methanium.veiled.client.screen;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.methanium.veiled.client.ClientRoomSession;
import net.methanium.veiled.client.diagnostics.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class RoomDiagnosticsScreen extends VeiledSubScreen {
    private final ClientRoomSession.Token owner=ClientRoomSession.token();
    private String status="";
    private boolean pending;
    private int statusScroll;
    RoomDiagnosticsScreen(Screen parent){super(parent,Component.translatable("screen.veiled.room.diagnostics"));}
    @Override protected void init(){
        int w=Math.min(360,width-16),x=(width-w)/2,half=(w-4)/2;
        for(var mode:ClientDiagnosticsSettings.Mode.values()){
            action(x+mode.ordinal()%2*(half+4),28+mode.ordinal()/2*22,half,
                Component.literal(mode.name().toLowerCase(java.util.Locale.ROOT)),() -> ClientDiagnostics.mode(mode));
        }
        action(x,76,half,Component.translatable("screen.veiled.diagnostics.export"),ClientDiagnostics::exportLocal);
        action(x+half+4,76,half,Component.translatable("screen.veiled.diagnostics.test"),ClientDiagnostics::testUpload);
        action(x,98,half,Component.translatable("screen.veiled.diagnostics.profile_start"),() -> ClientDiagnostics.profile(true));
        action(x+half+4,98,half,Component.translatable("screen.veiled.diagnostics.profile_save"),() -> ClientDiagnostics.profile(false));
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),b -> onClose()).bounds(x,height-24,w,20).build());
    }
    private void action(int x,int y,int w,Component label,Supplier<CompletableFuture<String>> operation){
        addRenderableWidget(Button.builder(label,b -> {
            pending=true;rebuildWidgets();
            operation.get().whenComplete((message,failure) -> minecraft.execute(() -> {
                if(!owner.equals(ClientRoomSession.token()))return;
                pending=false;status=failure==null?message:Component.translatable("screen.veiled.diagnostics.failed").getString();statusScroll=0;
                if(minecraft.gui.screen()==this)rebuildWidgets();
            }));
        }).bounds(x,y,w,20).build()).active=!pending;
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics,int x,int y,float delta){
        super.extractRenderState(graphics,x,y,delta);
        int lineY=126,rows=Math.max(1,(height-156)/font.lineHeight);
        var lines=font.split(Component.literal(ClientDiagnostics.status()+"\n"+status),Math.max(1,width-16));
        statusScroll=Math.clamp(statusScroll,0,Math.max(0,lines.size()-rows));
        for(var line:lines.stream().skip(statusScroll).limit(rows).toList()){graphics.text(font,line,8,lineY,0xFFFFFFFF,false);lineY+=font.lineHeight;}
    }
    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){statusScroll=Math.max(0,statusScroll-(int)Math.signum(vertical));return true;}
    @Override public void refreshFromView(){}
}
