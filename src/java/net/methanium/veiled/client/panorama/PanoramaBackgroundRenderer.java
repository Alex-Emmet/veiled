package net.methanium.veiled.client.panorama;

import java.util.IdentityHashMap;
import net.methanium.veiled.client.panorama.minecraft.PanoramaTextures;
import net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.CubeMap;
import net.minecraft.client.renderer.state.gui.PanoramaRenderState;

public final class PanoramaBackgroundRenderer {
    private record Frame(PanoramaTextures textures,float pitch) {}
    private static final IdentityHashMap<PanoramaRenderState,Frame> frames=new IdentityHashMap<>();
    private PanoramaBackgroundRenderer() {}
    public static void extract(GuiGraphicsExtractor graphics,int width,int height,PanoramaPresentation.Snapshot presentation) {
        long started=net.methanium.veiled.client.diagnostics.ClientDiagnostics.start();
        try { extractFrame(graphics,width,height,presentation); }
        finally {net.methanium.veiled.client.diagnostics.ClientDiagnostics.finish(net.methanium.veiled.debug.client.DiagnosticStage.PANORAMA_EXTRACT,started,1);}
    }
    private static void extractFrame(GuiGraphicsExtractor graphics,int width,int height,PanoramaPresentation.Snapshot presentation) {
        var client=Minecraft.getInstance();var state=client.gameRenderer.gameRenderState().guiRenderState;
        discard(state.panoramaRenderState);
        state.panoramaRenderState=null;
        var textures=presentation.textures();
        if(textures==null){client.gameRenderer.panorama().extractRenderState(graphics,width,height);return;}
        var panorama=new PanoramaRenderState(presentation.yaw());
        frames.put(panorama,new Frame(textures.retain(),presentation.pitch()));state.panoramaRenderState=panorama;
    }
    public static void draw(CubeMap fallback,float pitch,float yaw,PanoramaRenderState state) {
        long started=net.methanium.veiled.client.diagnostics.ClientDiagnostics.start();
        try { drawFrame(fallback,pitch,yaw,state); }
        finally {net.methanium.veiled.client.diagnostics.ClientDiagnostics.finish(net.methanium.veiled.debug.client.DiagnosticStage.PANORAMA_DRAW_SUBMIT,started,1);}
    }
    private static void drawFrame(CubeMap fallback,float pitch,float yaw,PanoramaRenderState state) {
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
