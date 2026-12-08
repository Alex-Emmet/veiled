package net.methanium.veiled.client.atmosphere.scene;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import net.methanium.veiled.client.atmosphere.scene.model.OpticalModelAtlas;
import net.methanium.veiled.client.atmosphere.scene.model.OpticalTextureUse;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainPublication.CommittedTile;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

final class OpticalAnimationChanges {
    private record Dependency(LongOpenHashSet opacitySections, LongOpenHashSet colourSections) {
        private Dependency() { this(new LongOpenHashSet(), new LongOpenHashSet()); }
    }

    private final Map<TextureAtlasSprite, Dependency> dependencies = new IdentityHashMap<>();
    private final Map<TextureAtlasSprite, Long> published = new IdentityHashMap<>();

    void updateResidents(Long2ObjectMap<CommittedTile> tiles, OpticalModelAtlas atlas) {
        dependencies.clear();
        var sectionsByModel = new Int2ObjectOpenHashMap<LongOpenHashSet>();
        for (var entry : tiles.long2ObjectEntrySet()) {
            var tile = entry.getValue().tile().resident();
            if (!tile.animatedAtlas()) continue;
            for (int model : tile.models()) {
                if (atlas.hasAnimatedSprite(model)) {
                    sectionsByModel.computeIfAbsent(model, key -> new LongOpenHashSet()).add(entry.getLongKey());
                }
            }
        }
        for (var entry : sectionsByModel.int2ObjectEntrySet()) {
            for (var animated : atlas.animatedSprites(entry.getIntKey()).entrySet()) {
                var sections = dependencies.computeIfAbsent(animated.getKey(), key -> new Dependency());
                if (animated.getValue().contains(OpticalTextureUse.OPACITY)) sections.opacitySections().addAll(entry.getValue());
                if (animated.getValue().contains(OpticalTextureUse.SURFACE_COLOUR)) sections.colourSections().addAll(entry.getValue());
            }
        }
        published.keySet().retainAll(dependencies.keySet());
    }

    boolean publish(OpticalChangePublication changes) {
        boolean edited = false;
        for (var entry : dependencies.entrySet()) {
            long revision = AnimatedBlockAtlas.current(entry.getKey());
            var previous = published.put(entry.getKey(), revision);
            if (revision == 0 || previous == null || revision != previous) {
                edited = true;
                entry.getValue().opacitySections().forEach(changes::visibilityChanged);
                entry.getValue().colourSections().forEach(changes::radianceChanged);
            }
        }
        return edited;
    }

    void clear() {
        dependencies.clear();
        published.clear();
    }
}
