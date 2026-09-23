package net.methanium.veiled.map;

import java.util.Collection;

import net.minecraft.core.BlockPos;

public final class MapWorkspaceService {
    private final double gap;

    public MapWorkspaceService() {
        this(16);
    }

    public MapWorkspaceService(double gap) {
        this.gap = gap;
    }

    public MapWorkspace allocate(String levelId, Collection<MapDefinition> maps,
            double requestedRadius, int y) {
        double x = 0;
        for (MapDefinition map : maps) {
            if (!levelId.equals(map.worldTemplateId()) || map.daySpawn() == null) continue;
            x = Math.max(x, map.daySpawn().x() + map.playArea().radius() + requestedRadius + gap);
        }
        return new MapWorkspace(levelId, BlockPos.containing(x, y, 0), (int) Math.ceil(requestedRadius));
    }

    public record MapWorkspace(String levelId, BlockPos origin, int workspaceRadius) {}
}
