package net.methanium.veiled.map.validation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.spatial.SpatialDestinations;

public final class PathBindingValidation {
    private PathBindingValidation() {}

    public static List<ValidationIssue> issues(MapDefinition map) {
        if (map.paths().destinationBindings().isEmpty()) return List.of();

        var destinations = LegacySourceReader.destinations(map);
        var used = new HashSet<DestinationKey>();
        var points = map.paths().points().stream().map(PathPoint::id).collect(Collectors.toSet());
        var issues = new ArrayList<ValidationIssue>();
        for (var binding : map.paths().destinationBindings()) {
            var subject = new PathIssueSubject.Binding(binding.destination(), binding.objectId());
            var destination = SpatialDestinations.resolve(binding, map, destinations);
            if (destination == null) {
                issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.paths.binding_missing_destination",
                    "paths", List.of(), null, subject));
            } else {
                var key = DestinationKey.of(destination.target());
                if (!used.add(key) || destinations.stream().filter(value -> key.equals(DestinationKey.of(value.target()))).count() > 1) {
                    issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.paths.binding_ambiguous_destination",
                        "paths", List.of(), null, subject));
                }
            }
            if (binding.pointIds().isEmpty()) {
                issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.paths.binding_empty",
                    "paths", List.of(), null, subject));
            }
            long missing = binding.pointIds().stream().filter(id -> !points.contains(id)).count();
            if (missing > 0) {
                issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.paths.binding_missing_points",
                    "paths", List.of(Long.toString(missing)), null, subject));
            }
        }
        return List.copyOf(issues);
    }
}
