package net.methanium.veiled.client.panorama.minecraft;

import net.methanium.veiled.hosting.catalogue.panorama.PanoramaLimits;

import java.nio.file.Path;
import java.util.Objects;
import java.util.function.Consumer;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import net.fabricmc.loader.api.FabricLoader;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.methanium.veiled.client.atmosphere.ClientRendererParameters;
import net.methanium.veiled.client.atmosphere.ClientShaderAtmosphere;
import net.methanium.veiled.client.atmosphere.scene.IrisOpticalScene.TerrainSnapshot;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.mixin.client.panorama.PanoramaRendererAccess;
import net.minecraft.client.*;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/** One square target and one readback at a time. Never changes the player's position or rotation. */
public final class MinecraftPanoramaCapture {
    public enum Phase { WAITING_FOR_SCENE, CAPTURING, ENCODING }
    public record View(Vec3 origin,float yaw,float pitch) {}
    public record Atmosphere(long clock, float sunAngle, float moonAngle, int moonPhase, float rain, Vec3 sky, Vec3 fog,
                             ClientRendererParameters.Snapshot rendererParameters,
                             ClientShaderAtmosphere.Snapshot serverParameters) {}
    private static final float[] YAW={-90,90,0,0,0,180},PITCH={0,0,-90,90,0,0};
    private static Run run;
    private static View extracting;
    private static final class Run {
        final Path root;
        final Consumer<Throwable> complete;
        final Object level;
        final Vec3 origin;
        final Atmosphere atmosphere;
        final long started=System.nanoTime();
        CaptureTarget target;
        TerrainSnapshot opticalSnapshot, faceOpticalSnapshot;
        volatile Phase phase=Phase.WAITING_FOR_SCENE;
        int face;
        boolean waiting,cancelled,opticalPending;
        Run(Path root,Consumer<Throwable> complete) {
            this.root=root;this.complete=complete;var client=Minecraft.getInstance();level=client.level;
            origin=client.gameRenderer.mainCamera().position();
            if (client.level == null) {
                atmosphere = null;
                return;
            }
            var probe = client.gameRenderer.mainCamera().attributeProbe();
            float delta = client.getDeltaTracker().getGameTimeDeltaPartialTick(true);
            var sky = probe.getValue(EnvironmentAttributes.SKY_COLOR, delta);
            atmosphere = new Atmosphere(client.level.getDefaultClockTime(),
                probe.getValue(EnvironmentAttributes.SUN_ANGLE, delta),
                probe.getValue(EnvironmentAttributes.MOON_ANGLE, delta),
                probe.getValue(EnvironmentAttributes.MOON_PHASE, delta).index(),
                Math.clamp(client.level.getRainLevel(delta), 0.0f, 1.0f),
                new Vec3(sky.x(), sky.y(), sky.z()), capturedFogColor(), ClientRendererParameters.snapshot(),
                ClientShaderAtmosphere.snapshot());
        }
    }
    private MinecraftPanoramaCapture() {}

    private static Vec3 capturedFogColor() {
        if (!FabricLoader.getInstance().isModLoaded("iris")) return Vec3.ZERO;
        Vector3d color = CapturedRenderingState.INSTANCE.getFogColor();
        return new Vec3(color.x, color.y, color.z);
    }

    private static final class CaptureTarget extends RenderTarget {
        CaptureTarget(){
            super("Veiled panorama capture",GpuFormat.RGBA8_UNORM,GpuFormat.D32_FLOAT);
            try{resize(PanoramaLimits.EDGE,PanoramaLimits.EDGE);}
            catch(RuntimeException | OutOfMemoryError failure){RenderSystem.queueFencedTask(this::destroyBuffers);throw failure;}
        }
    }
    public static View view() { return extracting; }

    public static Atmosphere atmosphere() {
        return extracting == null || run == null ? null : run.atmosphere;
    }

    public static boolean wantsOpticalScene() {
        return extracting != null && run != null && (run.face == 0 || run.opticalSnapshot != null);
    }

    public static void observeOpticalScene(TerrainSnapshot snapshot, boolean pending) {
        if (extracting == null || run == null) return;
        run.faceOpticalSnapshot = snapshot;
        run.opticalPending = pending;
    }

    public static boolean busy() { return run!=null; }
    public static Phase phase(){return run==null?null:run.phase;}
    public static void begin(Path root,Consumer<Throwable> complete) {
        if(run!=null)throw new IllegalStateException("Panorama capture already owns the renderer");
        run=new Run(root,complete);
    }
    public static void cancel() { if(run!=null)run.cancelled=true; }
    public static void frame() {
        var current=run;if(current==null || current.waiting)return;
        var client=Minecraft.getInstance();
        if(current.cancelled || client.level!=current.level || client.player==null || System.nanoTime()-current.started>60_000_000_000L) {
            finish(current,new java.util.concurrent.CancellationException("Capture expired or its scene changed"));return;
        }
        var renderer=client.gameRenderer;var access=(PanoramaRendererAccess)renderer;
        var original=renderer.mainRenderTarget();int width=client.getWindow().getWidth(),height=client.getWindow().getHeight();
        boolean outline=access.veiled$outline();
        try {
            if(current.target==null)current.target=new CaptureTarget();
            extracting=new View(current.origin,YAW[current.face],PITCH[current.face]);
            access.veiled$target(current.target);renderer.setRenderBlockOutline(false);
            client.getWindow().setWidth(PanoramaLimits.EDGE);client.getWindow().setHeight(PanoramaLimits.EDGE);
            renderer.mainCamera().enablePanoramicMode();renderer.update(DeltaTracker.ONE);renderer.extract(DeltaTracker.ONE,true);
            var scene=renderer.gameRenderState().levelRenderState;
            // Walking and damage camera offsets would break the shared cubemap edge directions.
            scene.cameraRenderState.entityRenderState.isPlayer=false;
            scene.cameraRenderState.entityRenderState.isLiving=false;
            renderer.gameRenderState().guiRenderState.isHudHidden=true;
            scene.entityRenderStates.clear();scene.playerRenderState.reset();scene.particlesRenderState.reset();scene.weatherRenderState.reset();
            current.faceOpticalSnapshot = null;
            current.opticalPending = false;
            renderer.renderLevel();
            if (current.face != 0 && !Objects.equals(current.opticalSnapshot, current.faceOpticalSnapshot)) {
                finish(current, new java.util.concurrent.CancellationException("Panorama optical scene changed"));
                return;
            }
            if (!client.levelRenderer.hasRenderedAllSections() || current.opticalPending) {
                current.phase = Phase.WAITING_FOR_SCENE;
                return;
            }
            current.opticalSnapshot = current.faceOpticalSnapshot;
            current.phase=Phase.CAPTURING;
            current.waiting=true;
            readback(current);
        }catch(RuntimeException | OutOfMemoryError failure){current.waiting=false;finish(current,failure);}
        finally {
            extracting=null;access.veiled$target(original);renderer.setRenderBlockOutline(outline);
            client.getWindow().setWidth(width);client.getWindow().setHeight(height);renderer.mainCamera().disablePanoramicMode();
            renderer.gameRenderState().guiRenderState.reset();
            renderer.update(DeltaTracker.ONE);
        }
    }
    private static void readback(Run current){
        var client=Minecraft.getInstance();int edge=PanoramaLimits.EDGE;var source=current.target.getColorTexture();
        var buffer=RenderSystem.getDevice().createBuffer(() -> "Veiled panorama readback",9,(long)edge*edge*source.getFormat().blockSize());
        try {
            RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(source,buffer,0L,() -> {
                NativeImage image=null;
                try(buffer;var mapped=buffer.map(true,false)){
                    image=new NativeImage(edge,edge,false);
                    for(int y=0;y<edge;y++)for(int x=0;x<edge;x++)image.setPixelABGR(x,edge-y-1,mapped.data().getInt((x+y*edge)*source.getFormat().blockSize())|0xFF000000);
                }catch(RuntimeException | OutOfMemoryError failure){
                    if(image!=null)image.close();client.execute(() -> {current.waiting=false;finish(current,failure);});return;
                }
                current.phase=Phase.ENCODING;
                net.methanium.veiled.client.panorama.ClientPanoramas.encodeFace(current.root,current.face,image).whenComplete((ignored,failure) -> client.execute(() -> {
                    current.waiting=false;
                    if(failure!=null || current.cancelled || client.level!=current.level){finish(current,failure==null?new java.util.concurrent.CancellationException():failure);return;}
                    if(++current.face==6)finish(current,null);else current.phase=Phase.WAITING_FOR_SCENE;
                }));
            },0);
        }catch(RuntimeException | OutOfMemoryError failure){buffer.close();throw failure;}
    }
    private static void finish(Run current,Throwable failure) {
        if(current.target!=null)RenderSystem.queueFencedTask(current.target::destroyBuffers);
        if(run==current)run=null;current.complete.accept(failure);
    }
}
