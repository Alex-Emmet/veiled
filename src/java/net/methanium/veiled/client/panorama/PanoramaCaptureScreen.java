package net.methanium.veiled.client.panorama;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class PanoramaCaptureScreen extends Screen {
    private final Screen parent;
    private Button back;
    public PanoramaCaptureScreen(Screen parent){super(Component.translatable("panorama.veiled.capture"));this.parent=parent;}
    @Override protected void init(){back=addRenderableWidget(Button.builder(Component.translatable(ClientPanoramas.busy()?"gui.cancel":"gui.back"),b -> onClose()).bounds(width/2-80,height-36,160,20).build());}
    @Override public void tick(){back.setMessage(Component.translatable(ClientPanoramas.busy()?"gui.cancel":"gui.back"));}
    @Override public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float delta){
        super.extractRenderState(g,x,y,delta);
        int top=height/2-30;
        for(var line:font.split(Component.translatable(ClientPanoramas.status()),Math.min(360,width-24))){g.text(font,line,Math.max(12,width/2-180),top,0xFFFFFFFF,false);top+=12;}
        top+=12;
        for(var line:font.split(Component.translatable("panorama.veiled.policy"),Math.min(360,width-24))){g.text(font,line,Math.max(12,width/2-180),top,0xFFCCCCCC,false);top+=12;}
    }
    @Override public void onClose(){if(ClientPanoramas.busy())ClientPanoramas.cancel();minecraft.gui.setScreen(parent);}
    @Override public boolean isPauseScreen(){return false;}
}
