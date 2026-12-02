package net.methanium.veiled.client.screen.widgets;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.state.gui.GuiRenderState;

/** Owns a texture until its cache or viewer and every extracted frame release it. */
public final class GuiTextureLease {
    private final Runnable retire;
    private int references = 1;

    public GuiTextureLease(Runnable retire) { this.retire = retire; }

    public synchronized void retain() {
        if (references == 0) throw new IllegalStateException("Texture already retired");
        references++;
    }

    public synchronized void release() {
        if (references == 0) throw new IllegalStateException("Texture already retired");
        if (--references == 0) RenderSystem.queueFencedTask(retire);
    }

    public void retainFor(GuiRenderState state) {
        ((GuiTextureLeaseHolder) state).veiled$retainTexture(this);
    }
}
