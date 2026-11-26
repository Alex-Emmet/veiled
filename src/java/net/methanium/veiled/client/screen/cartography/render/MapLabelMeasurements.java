package net.methanium.veiled.client.screen.cartography.render;

import java.util.LinkedHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.locale.Language;
import net.minecraft.server.packs.resources.ResourceManager;

final class MapLabelMeasurements {
    private static final int CACHE_SIZE = 2048;
    private static final int LABELS_PER_FRAME = 128;
    private final LinkedHashMap<String, Integer> widths = new LinkedHashMap<>(16, 0.75f, true);
    private Font font;
    private Language language;
    private ResourceManager resources;
    private long epoch;
    private int remaining = LABELS_PER_FRAME;

    long use(Minecraft client) {
        var nextLanguage = Language.getInstance();
        var nextResources = client.getResourceManager();
        if (font != client.font || language != nextLanguage || resources != nextResources) {
            widths.clear();
            font = client.font;
            language = nextLanguage;
            resources = nextResources;
            epoch++;
        }
        return epoch;
    }

    Integer width(String text) {
        var measured = widths.get(text);
        if (measured != null) return measured;
        if (remaining == 0) return null;
        remaining--;
        measured = font.width(text);
        widths.put(text, measured);
        if (widths.size() > CACHE_SIZE) widths.pollFirstEntry();
        return measured;
    }

    void beginFrame() { remaining = LABELS_PER_FRAME; }
}
