package net.methanium.veiled.map.validation;

import java.util.UUID;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;

public sealed interface PathIssueSubject {
    record Point(UUID id) implements PathIssueSubject {}
    record Link(UUID id) implements PathIssueSubject {}
    record Requirement(UUID id, UUID destinationId) implements PathIssueSubject {}

    record Binding(DestinationKey destination, UUID objectId) implements PathIssueSubject {
        public Binding(DestinationKey destination) { this(destination, null); }
    }

    default boolean exists(PathNetworkDefinition paths) {
        return switch (this) {
            case Point point -> paths.points().stream().anyMatch(value -> value.id().equals(point.id()));
            case Link link -> paths.links().stream().anyMatch(value -> value.id().equals(link.id()));
            case Requirement ignored -> false;
            case Binding binding -> paths.destinationBindings().stream()
                .anyMatch(value -> binding.objectId() == null ? value.destination().equals(binding.destination())
                    : binding.objectId().equals(value.objectId()));
        };
    }
}
