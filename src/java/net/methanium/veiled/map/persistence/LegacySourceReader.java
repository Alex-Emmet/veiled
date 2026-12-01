package net.methanium.veiled.map.persistence;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapIds;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathDestinationBinding;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;

public final class LegacySourceReader implements View {
    public record Input(String mapId, String filename, int schema, long revision, long artifactRevision,
                        long bytes, String sha256, UUID sourceMapId) {}

    public enum BindingProblem { UNKNOWN_DESTINATION, AMBIGUOUS_DESTINATION, CONFLICTING_APPROACHES, MISSING_POINT }

    public record UnresolvedBinding(UUID id, DestinationKey legacyKey, UUID sourceObjectId, Configuration configuration,
                                    BindingProblem problem, List<UUID> candidates, List<UUID> pointIds) {}

    public record Captured(Input input, LegacySourceReader source) {}

    private final Revision revision;
    private final List<PathPoint> points;
    private final Map<UUID, PathPoint> pointsById;
    private final List<PathLink> links;
    private final List<Destination> destinations;
    private final Map<UUID, Destination> destinationsById;
    private final List<Approach> approaches;
    private final Set<UUID> explicit;
    private final List<UnresolvedBinding> unresolved;

    public static Captured capture(Path file) throws IOException {
        String map = file.getParent().getFileName().toString();
        String filename = file.getFileName().toString();
        if (!MapIds.valid(map) || !Set.of("map.json", "draft.json").contains(filename)) {
            throw new IOException("Invalid legacy source identity: " + file);
        }
        byte[] bytes;
        try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            bytes = stream.readNBytes(MapStore.MAX_DOCUMENT_BYTES + 1);
        }
        if (bytes.length > MapStore.MAX_DOCUMENT_BYTES) throw new IOException("Legacy source exceeds the size limit: " + file);

        try {
            var json = StrictJson.parse(bytes);
            int schema = Math.toIntExact(StrictJson.integer(json, "schemaVersion"));
            var definition = MapStore.decodeSource(json, map, false, file.getParent());
            if (definition.revision() < 1) throw new IOException("Invalid legacy map revision");
            UUID sourceMapId = identity("map/" + map + "/" + filename);
            return new Captured(new Input(map, filename, schema, definition.revision(), definition.artifactRevision(),
                bytes.length, PackageHashes.sha256(bytes), sourceMapId), new LegacySourceReader(definition, sourceMapId));
        } catch (IOException | RuntimeException failure) {
            throw new IOException("Could not decode legacy map source " + file, failure);
        }
    }

    public LegacySourceReader(MapDefinition map, UUID sourceMapId) {
        revision = new Revision(sourceMapId, map.revision());
        points = map.paths().points();
        links = map.paths().links();
        destinations = destinations(map);

        var byKey = new HashMap<DestinationKey, Set<UUID>>();
        var byId = new HashMap<UUID, Destination>();
        for (var destination : destinations) {
            if (byId.putIfAbsent(destination.id(), destination) != null) {
                throw new IllegalArgumentException("Duplicate destination identity: " + destination.id());
            }
            addKey(byKey, destination.target(), destination.id());
        }
        destinationsById = Map.copyOf(byId);
        destinations.stream().filter(value -> value.destinationKind() == DestinationKind.MEETING).findFirst().ifPresent(meeting -> {
            var area = meeting.target().target();
            for (var slot : map.playerSlots()) {
                var seat = slot.meetingSeat();
                if (seat != null && area.contains(seat.x(), seat.y(), seat.z())) addKey(byKey, seat, meeting.id());
            }
        });
        var indexedPoints = new HashMap<UUID, PathPoint>();
        for (var point : points) indexedPoints.put(point.id(), point);
        pointsById = Map.copyOf(indexedPoints);

        var relationships = new ArrayList<Approach>();
        var configured = new HashSet<UUID>();
        var broken = new ArrayList<UnresolvedBinding>();
        var resolved = new HashMap<UUID, List<PathDestinationBinding>>();
        for (var binding : map.paths().destinationBindings()) {
            var candidates = binding.objectId() == null
                ? byKey.getOrDefault(binding.destination(), Set.of()).stream().sorted().toList()
                : byId.containsKey(binding.objectId()) ? List.of(binding.objectId()) : List.<UUID>of();
            if (candidates.size() != 1) {
                var problem = candidates.isEmpty() ? BindingProblem.UNKNOWN_DESTINATION : BindingProblem.AMBIGUOUS_DESTINATION;
                broken.add(unresolved(map.id(), binding, problem, candidates, binding.pointIds()));
                continue;
            }
            resolved.computeIfAbsent(candidates.getFirst(), ignored -> new ArrayList<>()).add(binding);
        }

        for (var entry : resolved.entrySet()) {
            UUID destination = entry.getKey();
            var bindings = entry.getValue();
            var approved = bindings.getFirst().pointIds();
            var candidate = List.of(destination);
            configured.add(destination);
            if (bindings.stream().anyMatch(binding -> !approved.equals(binding.pointIds()))) {
                for (var binding : bindings) {
                    broken.add(unresolved(map.id(), binding, BindingProblem.CONFLICTING_APPROACHES, candidate, binding.pointIds()));
                }
                continue;
            }
            var missing = new ArrayList<UUID>();
            for (UUID point : approved) {
                if (pointsById.containsKey(point)) {
                    relationships.add(new Approach(approachId(destination, point), destination, point));
                } else {
                    missing.add(point);
                }
            }
            if (!missing.isEmpty()) {
                for (var binding : bindings) {
                    broken.add(unresolved(map.id(), binding, BindingProblem.MISSING_POINT, candidate, missing));
                }
            }
        }
        approaches = relationships.stream().sorted(Comparator.comparing(Approach::id)).toList();
        explicit = Set.copyOf(configured);
        unresolved = broken.stream().sorted(Comparator.comparing(UnresolvedBinding::id)).toList();
    }

    private static void addKey(Map<DestinationKey, Set<UUID>> keys, PositionRegion region, UUID id) {
        keys.computeIfAbsent(DestinationKey.of(region), ignored -> new HashSet<>()).add(id);
    }

    private static UnresolvedBinding unresolved(String map, PathDestinationBinding binding, BindingProblem problem,
            List<UUID> candidates, List<UUID> points) {
        UUID id = identity("legacy-binding/" + map + "/" + binding.identity());
        return new UnresolvedBinding(id, binding.destination(), binding.objectId(),
            Configuration.EXPLICIT, problem, List.copyOf(candidates), List.copyOf(points));
    }

    public static List<Destination> destinations(MapDefinition map) {
        var values = new ArrayList<Destination>();
        visitDestinations(map, values::add);
        return values.stream().sorted(Comparator.comparing(Destination::id)).toList();
    }

    @FunctionalInterface
    public interface DestinationVisitor<E extends Exception> {
        void accept(Destination value) throws E;
    }

    public static <E extends Exception> void visitDestinations(MapDefinition map, DestinationVisitor<E> visitor) throws E {
        String mapId = map.id();
        visit(visitor, mapId, "day-spawn", DestinationKind.SPAWN, map.daySpawn());
        for (var location : map.spatial().locations()) {
            var target = location.target();
            UUID id = destinationId(mapId, "location/" + location.id(), target);
            visitor.accept(new Destination(id, DestinationKind.LOCATION, new PositionRegion(target.target()),
                Optional.of(new LocationPresentation(location.id(), location.labelKey()))));
        }
        if (map.kind() == MapKind.MATCH) {
            visit(visitor, mapId, "meeting-area", DestinationKind.MEETING, map.meetingArea());
            for (int i = 0; i < map.playerSlots().size(); i++) {
                var slot = map.playerSlots().get(i);
                visit(visitor, mapId, "home/" + i, DestinationKind.HOME, slot.house());
            }
            for (int i = 0; i < map.executionPositions().size(); i++) {
                visit(visitor, mapId, "execution/" + i, DestinationKind.EXECUTION, map.executionPositions().get(i));
            }
        }
    }

    private static <E extends Exception> void visit(DestinationVisitor<E> visitor, String mapId, String key,
            DestinationKind kind, PositionRegion target) throws E {
        if (target == null) return;
        visitor.accept(new Destination(destinationId(mapId, key, target), kind, new PositionRegion(target.target())));
    }

    public static UUID destinationId(String mapId, String key, PositionRegion target) {
        return Objects.requireNonNullElseGet(target.objectId(), () -> identity("destination/" + mapId + "/" + key));
    }

    public static UUID approachId(UUID destination, UUID point) {
        return identity("approach/" + destination + "/" + point);
    }

    public static UUID identity(String key) {
        return UUID.nameUUIDFromBytes(("veiled/legacy-source/v1/" + key).getBytes(StandardCharsets.UTF_8));
    }

    public List<UnresolvedBinding> unresolvedBindings() { return unresolved; }

    @Override public Revision revision() { return revision; }

    @Override public Optional<PathPoint> point(UUID id) {
        return Optional.ofNullable(pointsById.get(id));
    }

    @Override public Optional<Destination> destination(UUID id) {
        return Optional.ofNullable(destinationsById.get(id));
    }

    @Override public Optional<Policy> policy(UUID destinationId) {
        return destination(destinationId).map(value ->
            new Policy(value.id(), explicit.contains(value.id()) ? Configuration.EXPLICIT : Configuration.UNCONFIGURED));
    }

    @Override public Page<PathPoint> points(long after, Allowance allowance) {
        return page(points, after, allowance, 128, value -> true);
    }

    @Override public Page<PathPoint> points(Cell cell, long after, Allowance allowance) {
        return page(points, after, allowance, 128, value -> Cell.containing(value).equals(cell));
    }

    @Override public Page<PathLink> links(long after, Allowance allowance) {
        return page(links, after, allowance, 192, value -> true);
    }

    @Override public Page<PositionedLink> links(Cell cell, long after, Allowance allowance) {
        var matching = page(links, after, new Allowance(allowance.rows(), allowance.decodedBytes(), allowance.work() / 3),
            512, link -> PathLinkCell.intersects(cell, position(link)));
        return new Page<>(revision, matching.values().stream().map(this::position).toList(),
            matching.scannedThrough(), matching.exhausted());
    }

    private PositionedLink position(PathLink link) {
        return new PositionedLink(link, pointsById.get(link.fromId()), pointsById.get(link.toId()));
    }

    @Override public Page<Destination> destinations(long after, Allowance allowance) {
        return page(destinations, after, allowance, 1_024, value -> true);
    }

    @Override public Page<Approach> approaches(long after, Allowance allowance) {
        return page(approaches, after, allowance, 192, value -> true);
    }

    @Override public Page<Tombstone> tombstones(long after, Allowance allowance) {
        return new Page<>(revision, List.of(), after, true);
    }

    @Override public Page<PathLink> incidentLinks(UUID point, long after, Allowance allowance) {
        return page(links, after, allowance, 192, value -> value.touches(point));
    }

    @Override public Page<Approach> approaches(UUID destination, long after, Allowance allowance) {
        return page(approaches, after, allowance, 192, value -> value.destinationId().equals(destination));
    }

    private <T> Page<T> page(List<T> values, long after, Allowance allowance, int bytes, Predicate<T> include) {
        if (after < -1) throw new IllegalArgumentException("Invalid source cursor");
        int rows = (int) Math.min(allowance.rows(), allowance.decodedBytes() / bytes);
        if (rows == 0) throw new IllegalArgumentException("Read allowance cannot admit one source value");
        if (after >= values.size() - 1L) return new Page<>(revision, List.of(), after, true);
        var page = new ArrayList<T>();
        int index = Math.toIntExact(after + 1);
        int end = (int) Math.min(values.size(), (long) index + allowance.work());
        while (index < end && page.size() < rows) {
            T value = values.get(index++);
            if (include.test(value)) page.add(value);
        }
        return new Page<>(revision, page, index - 1L, index == values.size());
    }

    @Override public void close() {}
}
