package net.methanium.veiled.client.atmosphere.scene;

import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.backend.opengl.GlTextureView;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.reflection.ReflectionControlAtlas;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL45C;

final class ActorAtlas {
    private static final int ATLAS_SIZE = RendererContract.SCENE_ACTOR_ATLAS_SIZE;

    private final int atlas;
    private final Map<RenderType, GlTextureView> textures = new IdentityHashMap<>();
    private final Map<Region, Position> regions = new HashMap<>();
    private final Set<Region> refreshed = new HashSet<>();
    private int atlasX, atlasY, shelfHeight;
    private boolean atlasFull;
    private int resourceEpoch;
    private SceneCaptureBudget budget;
    private boolean transferDeferred, capacityDeferred;

    ActorAtlas(int atlas) {
        this.atlas = atlas;
    }

    int texture() { return atlas; }

    void reset() {
        atlasX = atlasY = shelfHeight = 0;
        atlasFull = false;
        regions.clear();
    }

    void beginFrame(SceneCaptureBudget publicationBudget, int epoch) {
        budget = publicationBudget;
        resourceEpoch = epoch;
        transferDeferred = capacityDeferred = false;
        textures.clear();
        refreshed.clear();
        if (atlasFull) reset();
    }

    boolean takeTransferDeferred() {
        boolean deferred = transferDeferred;
        transferDeferred = false;
        return deferred;
    }

    boolean takeCapacityDeferred() {
        boolean deferred = capacityDeferred;
        capacityDeferred = false;
        return deferred;
    }

    long copyNanos() { return budget.phaseNanos(SceneCaptureBudget.Phase.ACTOR_SPRITE_COPY); }

    void close() {
        GL45C.glDeleteTextures(atlas);
    }

    static int texture(int width, int height, int format) {
        int texture = GL45C.glCreateTextures(GL45C.GL_TEXTURE_2D);
        if (texture == 0) return 0;
        GL45C.glTextureStorage2D(texture, 1, format, width, height);
        GL45C.glTextureParameteri(texture, GL45C.GL_TEXTURE_MIN_FILTER, GL45C.GL_NEAREST);
        GL45C.glTextureParameteri(texture, GL45C.GL_TEXTURE_MAG_FILTER, GL45C.GL_NEAREST);
        if (GL45C.glGetTextureLevelParameteri(texture, 0, GL45C.GL_TEXTURE_INTERNAL_FORMAT) == format) return texture;
        GL45C.glDeleteTextures(texture);
        return 0;
    }

    Position region(RenderType type, TextureAtlasSprite sprite) {
        if (!textures.containsKey(type)) {
            GlTextureView view = null;
            for (var binding : type.prepare().textures()) {
                if (binding.name().equals("Sampler0") && binding.textureView() instanceof GlTextureView textureView) {
                    view = textureView;
                    break;
                }
            }
            textures.put(type, view);
        }

        var view = textures.get(type);
        if (view == null || view.isClosed()) return null;
        int mip = view.baseMipLevel();
        int width = view.texture().getWidth(mip), height = view.texture().getHeight(mip);
        int x = sprite == null ? 0 : Math.round(sprite.getU0() * width);
        int y = sprite == null ? 0 : Math.round(sprite.getV0() * height);
        int regionWidth = sprite == null ? width : Math.max(1, sprite.contents().width() >> mip);
        int regionHeight = sprite == null ? height : Math.max(1, sprite.contents().height() >> mip);
        var region = new Region(view.texture(), sprite, mip, x, y, regionWidth, regionHeight);
        var content = contentStamp(region);
        Position position = regions.get(region);
        if (position != null) {
            boolean changed = !java.util.Objects.equals(position.content(), content);
            if (!changed && (content != null || refreshed.contains(region))) return position;

            if (!copyRegion(view, region, position)) return null;
            refreshed.add(region);
            if (changed) {
                position = new Position(position.width(), position.height(), position.offsetX(), position.offsetY(),
                    position.min(), position.max(), position.controlSlot(), content);
                regions.put(region, position);
            }
            return position;
        }

        int format = GL45C.glGetTextureLevelParameteri(view.glId(), mip, GL45C.GL_TEXTURE_INTERNAL_FORMAT);
        if ((format == GL45C.GL_RGBA8 || format == GL45C.GL_SRGB8_ALPHA8)
                && x + regionWidth <= width && y + regionHeight <= height) {
            if (regionWidth > ATLAS_SIZE || regionHeight > ATLAS_SIZE) {
                capacityDeferred = true;
                return null;
            }
            if (atlasX + regionWidth > ATLAS_SIZE) {
                atlasX = 0;
                atlasY += shelfHeight;
                shelfHeight = 0;
            }
            if (atlasY + regionHeight <= ATLAS_SIZE) {
                position = new Position(width, height, atlasX - x, atlasY - y,
                    atlasX | atlasY << 16, (atlasX + regionWidth - 1) | (atlasY + regionHeight - 1) << 16,
                    ReflectionControlAtlas.controlSlot(sprite, view.texture()), content);
                if (!copyRegion(view, region, position)) return null;
                regions.put(region, position);
                refreshed.add(region);
                atlasX += regionWidth;
                shelfHeight = Math.max(shelfHeight, regionHeight);
            } else {
                atlasFull = capacityDeferred = true;
            }
        }
        return position;
    }

    private ContentStamp contentStamp(Region region) {
        if (region.sprite() != null) {
            if (!region.sprite().contents().isAnimated()) return new ContentStamp(region, resourceEpoch, 0);

            long revision = AnimatedBlockAtlas.current(region.texture(), region.sprite());
            return revision == 0 ? null : new ContentStamp(region, resourceEpoch, revision);
        }
        long revision = ActorTextureRevisions.current(region.texture());
        return revision == 0 ? null : new ContentStamp(region, resourceEpoch, revision);
    }

    private boolean copyRegion(GlTextureView view, Region region, Position position) {
        long bytes = 4L * region.width * region.height;
        if (!budget.hasCpuTime() || !budget.reserveTransfer(bytes)) {
            transferDeferred = true;
            return false;
        }
        long start = budget.startPhase();
        GL45C.glCopyImageSubData(view.glId(), GL45C.GL_TEXTURE_2D, region.level, region.x, region.y, 0,
            atlas, GL45C.GL_TEXTURE_2D, 0, region.x + position.offsetX, region.y + position.offsetY,
            0, region.width, region.height, 1);
        budget.endPhase(SceneCaptureBudget.Phase.ACTOR_SPRITE_COPY, start);
        budget.submitted(bytes);
        if (GL45C.glGetError() != GL45C.GL_NO_ERROR) {
            regions.remove(region);
            refreshed.remove(region);
            transferDeferred = true;
            return false;
        }
        return true;
    }

    record Region(GpuTexture texture, TextureAtlasSprite sprite, int level, int x, int y, int width, int height) {}
    record ContentStamp(Region region, int resourceEpoch, long revision) {}
    record Position(int width, int height, int offsetX, int offsetY, int min, int max, int controlSlot,
            ContentStamp content) {}

}
