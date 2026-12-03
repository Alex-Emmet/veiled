package net.methanium.veiled.map.authoring;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.persistence.AuthoredNavigation.*;

public sealed interface PathCorridorEdit permits PathCorridorEdit.Connect, PathCorridorEdit.Split {
    record Connect(UUID linkId, UUID from, UUID to, PathLink.Direction direction, UUID corridorId,
            Envelope envelope, Set<Traversal> traversals, List<Control> controls, List<EntryBinding> entries)
            implements PathCorridorEdit {
        public Connect {
            Objects.requireNonNull(linkId);
            Objects.requireNonNull(from);
            Objects.requireNonNull(to);
            Objects.requireNonNull(direction);
            Objects.requireNonNull(corridorId);
            Objects.requireNonNull(envelope);
            traversals = Set.copyOf(traversals);
            controls = List.copyOf(controls);
            entries = List.copyOf(entries);
        }
    }

    record Split(UUID corridorId, ShapeLocation cut, UUID firstLink, UUID secondLink, UUID firstCorridor, UUID secondCorridor,
            Gate gate) implements PathCorridorEdit {
        public Split {
            Objects.requireNonNull(corridorId);
            Objects.requireNonNull(cut);
            Objects.requireNonNull(firstLink);
            Objects.requireNonNull(secondLink);
            Objects.requireNonNull(firstCorridor);
            Objects.requireNonNull(secondCorridor);
            Objects.requireNonNull(gate);
        }
    }
}
