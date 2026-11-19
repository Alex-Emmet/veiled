package net.methanium.veiled.client.panorama;

import net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

public final class PanoramaPreviewScreen extends Screen {
    private final Screen parent;
    private final MapPanoramaRef reference;
    private final boolean editor;
    private final net.methanium.veiled.hosting.catalogue.release.MapRelease release;
    private float yaw,pitch;
    private final PanoramaPresentation presentation = new PanoramaPresentation();
    private Button heading;
    public PanoramaPreviewScreen(Screen parent,MapPanoramaRef reference,boolean editor){this(parent,reference,editor,null);}
    public PanoramaPreviewScreen(Screen parent,MapPanoramaRef reference,boolean editor,net.methanium.veiled.hosting.catalogue.release.MapRelease release){super(Component.translatable("panorama.veiled.preview"));this.parent=parent;this.reference=reference;this.editor=editor;this.release=release;}
    public MapPanoramaRef reference(){return reference;}
    public net.methanium.veiled.hosting.catalogue.release.MapRelease release(){return release;}
    @Override protected void init(){
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),b -> onClose()).bounds(8,height-28,80,20).build());
        addRenderableWidget(Button.builder(Component.translatable("panorama.veiled.rotation"),b -> {
            minecraft.options.panoramaSpeed().set(minecraft.options.panoramaSpeed().get()==0?1.0:0.0);minecraft.options.save();
        }).bounds(92,height-28,120,20).build());
        addRenderableWidget(Button.builder(Component.translatable("panorama.veiled.retry"),b -> ClientPanoramas.retry()).bounds(216,height-28,80,20).build());
        if(editor)heading=addRenderableWidget(Button.builder(Component.translatable("panorama.veiled.heading"),b -> {
            if (!presentation.displays(reference)) return;
            ClientPanoramas.edit(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Action.SET_YAW,presentation.snapshot(yaw,pitch).yaw());onClose();
        }).bounds(8,8,230,20).build());
        if (heading != null) heading.active = presentation.displays(reference);
    }
    public void advance(PanoramaFrameClock.Stamp stamp,boolean visible) {
        presentation.advance(stamp,reference,minecraft.options.panoramaSpeed().get(),visible);
        if (heading != null) heading.active = presentation.displays(reference);
    }
    public void reload(){presentation.reload();}
    @Override public void extractBackground(GuiGraphicsExtractor g,int x,int y,float delta){
        var snapshot=presentation.snapshot(yaw,pitch);
        PanoramaBackgroundRenderer.extract(g,width,height,snapshot);
        if(snapshot.veilAlpha()>0)g.fill(0,0,width,height,snapshot.veilAlpha()<<24);
        g.fill(0,height-36,width,height,0xA0000000);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event,double dx,double dy){yaw-=(float)dx*.2f;pitch=Math.clamp(pitch+(float)dy*.2f,-90,90);return true;}
    @Override public void onClose(){minecraft.gui.setScreen(parent);}
    @Override public void removed(){presentation.close();super.removed();}
    @Override public boolean isPauseScreen(){return false;}
}
