package net.methanium.veiled.infrastructure.navigation.compilation;

import static net.methanium.veiled.infrastructure.navigation.compilation.NavigationSamplingAnchors.tile;
import static net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex.key;
import static net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex.number;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.compilation.NavigationSamplingAnchors.Anchor;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.PathSourceRepository.Allowance;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.persistence.PathSourceScan;
import net.methanium.veiled.map.spatial.SpatialDestinations;
import net.minecraft.world.level.ChunkPos;
import org.h2.mvstore.MVMap;

public final class PinnedSamplingAnchors implements AutoCloseable {
    private static final Allowance PAGE = new Allowance(64, 64 * 1024, 128);
    private final NavigationScratchIndex index;
    private final MVMap<String, byte[]> anchors;
    private final Runnable checkpoint;

    public static PinnedSamplingAnchors open(Path scratch, View source, MapDefinition map, Runnable checkpoint) throws IOException {
        var index = new NavigationScratchIndex(scratch);
        try {
            var anchors = new PinnedSamplingAnchors(index, checkpoint);
            anchors.populate(source, map);
            return anchors;
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(index, failure);
            throw failure;
        }
    }

    private PinnedSamplingAnchors(NavigationScratchIndex index, Runnable checkpoint) {
        this.index = index;
        anchors = index.map("sampling-anchors");
        this.checkpoint = checkpoint;
    }

    private void populate(View source, MapDefinition map) throws IOException {
        long ordinal = 0;
        for (var target : SpatialDestinations.required(map)) {
            add("0" + number(ordinal++), target.x(), target.z());
        }
        var destinations = new PathSourceScan<>(source.revision(), source::destinations, PAGE);
        while (!destinations.exhausted()) {
            checkpoint.run();
            for (var destination : destinations.nextPage()) {
                var target = destination.target();
                add("0" + number(ordinal++), target.x(), target.z());
            }
        }
        var points = new PathSourceScan<>(source.revision(), source::points, PAGE);
        while (!points.exhausted()) {
            checkpoint.run();
            for (var point : points.nextPage()) {
                add("1" + key(point.id()), point.x(), point.z());
            }
        }
        index.flush();
    }

    private void add(String order, double x, double z) {
        var record = ByteBuffer.allocate(2 * Double.BYTES).putDouble(x).putDouble(z);
        anchors.put(prefix(tile(x), tile(z)) + order, record.array());
        index.changed();
    }

    NavigationSamplingAnchors window(NavigationCompileWindow window) {
        var center = window.center();
        int padding = NavigationCompileWindow.NEIGHBOR;
        var relevant = new LinkedHashSet<Anchor>();
        for (int x = tile(center.minBlockX() - padding); x <= tile(center.maxBlockX() + padding); x++) {
            for (int z = tile(center.minBlockZ() - padding); z <= tile(center.maxBlockZ() + padding); z++) {
                String prefix = prefix(x, z);
                var cursor = anchors.keyIterator(prefix);
                while (cursor.hasNext()) {
                    checkpoint.run();
                    String key = cursor.next();
                    if (!key.startsWith(prefix)) break;
                    var position = ByteBuffer.wrap(anchors.get(key));
                    var anchor = new Anchor(position.getDouble(), position.getDouble());
                    if (window.containsColumn(anchor.x(), anchor.z())) relevant.add(anchor);
                }
            }
        }
        return new NavigationSamplingAnchors(relevant);
    }

    private static String prefix(int x, int z) {
        return number(ChunkPos.pack(x, z));
    }

    @Override public void close() throws IOException {
        index.close();
    }
}
