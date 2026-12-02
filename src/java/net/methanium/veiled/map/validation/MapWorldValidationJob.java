package net.methanium.veiled.map.validation;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.server.level.ServerLevel;

public final class MapWorldValidationJob {
    public record Identity(String runtimeId, long contentRevision, long definitionRevision) {}
    private record Target(PositionRegion region, String path) {}

    private final ServerLevel level;
    private final Identity identity;
    private final List<Target> targets = new ArrayList<>();
    private final List<ValidationIssue> issues = new ArrayList<>();
    private int cursor;
    private boolean cancelled;

    public MapWorldValidationJob(ServerLevel level, MapDefinition map, Identity identity) {
        this.level = level;
        this.identity = identity;
        targets.add(new Target(map.daySpawn(), "daySpawn"));
        for (var location : map.spatial().locations()) {
            targets.add(new Target(location.target(), "spatial.locations[" + location.id() + "].target"));
        }
        if (map.kind() == MapKind.LOBBY) return;

        for (int i = 0; i < map.playerSlots().size(); i++) {
            var slot = map.playerSlots().get(i);
            targets.add(new Target(slot.house(), "playerSlots[" + i + "].house"));
            targets.add(new Target(slot.meetingSeat(), "playerSlots[" + i + "].meetingSeat"));
        }
        for (int i = 0; i < map.executionPositions().size(); i++) {
            targets.add(new Target(map.executionPositions().get(i), "executionPositions[" + i + "]"));
        }
    }

    public Identity identity() { return identity; }
    public int checked() { return cursor; }
    public boolean done() { return !cancelled && cursor == targets.size(); }
    public void cancel() { cancelled = true; }

    public void step(WorldWorkBudget budget) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Terrain validation requires the server thread");
        while (!cancelled && cursor < targets.size() && budget.tryProbe()) {
            var target = targets.get(cursor);
            MapWorldValidator.check(level, target.region(), target.path(), issues);
            cursor++;
        }
    }

    public ValidationReport report() {
        if (!done()) throw new IllegalStateException("Terrain validation is incomplete");
        return new ValidationReport(issues);
    }
}
