package net.methanium.veiled.client.panorama.minecraft;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.CubeMap;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;

/** Engine cubemap uploads and GUI-frame ownership stay inside the pinned Minecraft adapter. */
public final class PanoramaTextures {
    private final Identifier id;
    private final String digest;
    private final CubeMap cube;
    private int references=1;
    private boolean rejected;
    public boolean usable(){return !rejected && references>0;}
    public void reject(){rejected=true;}
    private static final class Uploaded extends AbstractTexture {
        Uploaded(Identifier id,NativeImage pixels) {
            var device=com.mojang.blaze3d.systems.RenderSystem.getDevice();
            int edge=pixels.getWidth();
            try {
                texture=device.createTexture(id::toString,21,com.mojang.renderpearl.api.GpuFormat.RGBA8_UNORM,edge,edge,6,1);
                textureView=device.createTextureView(texture);
                sampler=com.mojang.blaze3d.systems.RenderSystem.getSamplerCache().getClampToEdge(com.mojang.renderpearl.api.textures.FilterMode.LINEAR);
                var staging=device.createCommandEncoder().transientMemory().uploadStaging(pixels.getPixelBytes(),1L,16);
                for(int layer=0;layer<6;layer++)device.createCommandEncoder().copyBufferToTexture(staging,0,edge*layer,edge,edge*6,texture,0,0,edge,edge,0,layer);
            }catch(RuntimeException | OutOfMemoryError failure){com.mojang.blaze3d.systems.RenderSystem.queueFencedTask(this::close);throw failure;}
        }
    }
    public PanoramaTextures(String digest,NativeImage stacked) {
        this.digest=digest;
        id=Identifier.fromNamespaceAndPath("veiled","panorama/"+digest+"/"+java.util.UUID.randomUUID());
        var texture=new Uploaded(id,stacked);
        try { Minecraft.getInstance().getTextureManager().register(id,texture);cube=new CubeMap(id); }
        catch(RuntimeException | OutOfMemoryError failure){
            com.mojang.blaze3d.systems.RenderSystem.queueFencedTask(() -> {texture.close();Minecraft.getInstance().getTextureManager().release(id);});throw failure;
        }
    }
    public PanoramaTextures retain() { if(references<=0)throw new IllegalStateException("Retired panorama");references++;return this; }
    public String digest(){return digest;}
    public void draw(float pitch,float yaw) { cube.render(pitch,yaw); }
    public void release() {
        if(--references==0)com.mojang.blaze3d.systems.RenderSystem.queueFencedTask(() -> {
            cube.close();Minecraft.getInstance().getTextureManager().release(id);
        });
    }
}
