package net.methanium.veiled.client.panorama;

import java.util.IdentityHashMap;
import net.methanium.veiled.client.panorama.minecraft.PanoramaTextures;
import net.methanium.veiled.hosting.catalogue.MapPanoramaRef;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.CubeMap;
import net.minecraft.client.renderer.state.gui.PanoramaRenderState;

public final class PanoramaBackgroundRenderer {
    private record Frame(PanoramaTextures textures,float pitch) {}
    private static final IdentityHashMap<PanoramaRenderState,Frame> frames=new IdentityHashMap<>();
    private static MapPanoramaRef rotating;
    private static float rotation;
    public static float rotation(){return rotation;}
    private PanoramaBackgroundRenderer() {}
    public static void extract(GuiGraphicsExtractor graphics,int width,int height,MapPanoramaRef reference,float yaw,float pitch) {
        var client=Minecraft.getInstance();var state=client.gameRenderer.gameRenderState().guiRenderState;
        discard(state.panoramaRenderState);
        var textures=reference==null?null:ClientPanoramas.texture(reference.contentDigest());
        if(textures==null){client.gameRenderer.panorama().extractRenderState(graphics,width,height);return;}
        if(!reference.equals(rotating)){rotating=reference;rotation=0;}
        else rotation=(float)((rotation+client.getDeltaTracker().getRealtimeDeltaTicks()*.1*client.options.panoramaSpeed().get())%360);
        var panorama=new PanoramaRenderState(reference.initialYaw()+yaw+rotation);
        frames.put(panorama,new Frame(textures.retain(),pitch));state.panoramaRenderState=panorama;
    }
    public static void draw(CubeMap fallback,float pitch,float yaw,PanoramaRenderState state) {
        var frame=frames.get(state);
        if(frame==null)fallback.render(pitch,yaw);
        else try{frame.textures().draw(frame.pitch(),yaw);}
        catch(RuntimeException unavailable){
            ClientPanoramas.rejectTexture(frame.textures());fallback.render(pitch,yaw);
            net.methanium.veiled.Veiled.LOGGER.warn("Panorama rendering failed; using the resource-pack background",unavailable);
        }
    }
    public static void discard(PanoramaRenderState state) { var frame=frames.remove(state);if(frame!=null)frame.textures().release(); }
}
