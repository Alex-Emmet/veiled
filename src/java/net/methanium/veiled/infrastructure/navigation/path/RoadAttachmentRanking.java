package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

final class RoadAttachmentRanking {
    private static final int MAX_WORK = 384;

    private final Map<CompiledPathNetwork.Point, Double> targets;
    private final double upperBound;
    private int remaining = MAX_WORK;

    private RoadAttachmentRanking(Map<CompiledPathNetwork.Point, Double> targets, double upperBound) {
        this.targets = targets;
        this.upperBound = upperBound;
    }

    static RoadAttachmentRanking start(Vec3 origin, List<CompiledPathNetwork.Point> candidates,
            List<LocalConnectorSearch.Attachment> entries, Set<CompiledPathNetwork.Point> interiors,
            Map<UUID, Double> roadCosts, double incumbent) {
        var targets = new LinkedHashMap<CompiledPathNetwork.Point, Double>();
        double upperBound = 0;
        for (var point : candidates) {
            if (entries.stream().anyMatch(entry -> entry.point().equals(point))) continue;
            var roadCost = roadCosts.get(point.id());
            if (roadCost == null && !interiors.contains(point)) continue;
            double roadBound = interiors.contains(point) ? 0 : roadCost;
            double connectorBound = incumbent - roadBound + 1e-6;
            if (point.position().distanceTo(origin) > connectorBound) continue;
            targets.put(point, connectorBound);
            upperBound = Math.max(upperBound, connectorBound);
        }
        return targets.isEmpty() ? null : new RoadAttachmentRanking(targets, upperBound);
    }

    LocalConnectorSearch.Step advance(LocalConnectorSearch local, PathWork work) throws IOException {
        if (!work.available()) return new LocalConnectorSearch.Step.Incomplete();

        var points = List.copyOf(targets.keySet());
        int budget = Math.min(remaining, work.remaining());
        var probe = work.slice(budget);
        var result = local.advance(points, probe, false, upperBound);
        int used = budget - probe.remaining();
        remaining -= used;
        if (result instanceof LocalConnectorSearch.Step.AwaitingPage
                || remaining == 0 && result instanceof LocalConnectorSearch.Step.Incomplete) {
            result = new LocalConnectorSearch.Step.Complete(local.attachments(points), false);
        }
        if (result instanceof LocalConnectorSearch.Step.Complete(var entries, var exhausted)) {
            return new LocalConnectorSearch.Step.Complete(
                entries.stream().filter(entry -> entry.cost() <= targets.get(entry.point())).toList(), exhausted);
        }
        return result;
    }

    long retainedUnits() { return targets.size(); }
}
