package net.methanium.veiled.map.validation;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.spatial.SpatialDestinations;

public final class PathBindingValidation {
    private PathBindingValidation() {}

    public static List<ValidationIssue> issues(MapDefinition map) {
        if (map.paths().destinationBindings().isEmpty()) return List.of();

        var destinations = SpatialDestinations.required(map).stream().map(DestinationKey::of).collect(Collectors.toSet());
        var points = map.paths().points().stream().map(PathPoint::id).collect(Collectors.toSet());
        var issues = new ArrayList<ValidationIssue>();
        for (var binding : map.paths().destinationBindings()) {
            var subject = new PathIssueSubject.Binding(binding.destination());
            if (!destinations.contains(binding.destination())) {
                issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.paths.binding_missing_destination",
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
