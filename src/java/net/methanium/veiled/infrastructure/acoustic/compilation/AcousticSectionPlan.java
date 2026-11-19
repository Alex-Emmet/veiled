package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.model.geometry.PlayArea;

public final class AcousticSectionPlan {
    public record Key(int x, int y, int z) {}
    private AcousticSectionPlan() {}
    public static List<Key> create(AcousticGrid grid, PlayArea area) {
        int last = grid.cellCount() - 1;
        var result = new ArrayList<Key>();
        for (int x = grid.xAt(0) >> 4; x <= grid.xAt(last) >> 4; x++) {
            for (int z = grid.zAt(0) >> 4; z <= grid.zAt(last) >> 4; z++) {
                if (!area.intersectsChunk(x, z)) continue;
                for (int y = grid.yAt(0) >> 4; y <= grid.yAt(last) >> 4; y++) result.add(new Key(x, y, z));
            }
        }
        return List.copyOf(result);
    }
}
