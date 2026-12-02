package net.methanium.veiled.tutorial;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.map.spatial.TriggerVolume;

public final class TutorialLessonRegistry {
    private TutorialLessonRegistry() {}

    enum ArrivalPolicy { ENTER_AFTER_START, ALREADY_INSIDE_OR_ENTER }

    record EnterRegion(String id, ArrivalPolicy policy) {
        EnterRegion {
            SpatialMetadata.requireId(id);
            Objects.requireNonNull(policy);
        }

        boolean accepts(EnteredRegion evidence) { return id.equals(evidence.id()); }

        boolean satisfied(boolean wasInside, boolean isInside, boolean firstObservation) {
            return isInside && (!wasInside || firstObservation && policy == ArrivalPolicy.ALREADY_INSIDE_OR_ENTER);
        }
    }

    record EnteredRegion(String id) {}

    record Step(String id, String notice, EnterRegion requirement) {
        Step {
            SpatialMetadata.requireId(id);
            Objects.requireNonNull(requirement);
            if (notice.isBlank()) throw new IllegalArgumentException("Tutorial notice is empty");
        }
    }

    record Lesson(String id, String version, List<Step> steps) {
        Lesson {
            SpatialMetadata.requireId(id);
            steps = List.copyOf(steps);
            if (version.isBlank() || steps.isEmpty() || steps.stream().map(Step::id).distinct().count() != steps.size())
                throw new IllegalArgumentException("Invalid tutorial lesson");
        }

        Step step(String id) {
            return steps.stream().filter(step -> step.id().equals(id)).findFirst().orElse(null);
        }

        Step resume(TutorialProgress saved) {
            var checkpoint = step(saved.checkpointId());
            if (checkpoint == null) return null;
            var expected = steps.subList(0, steps.indexOf(checkpoint)).stream()
                .map(Step::id).collect(java.util.stream.Collectors.toUnmodifiableSet());
            return expected.equals(saved.completedSteps()) ? checkpoint : null;
        }

        Step next(Step step) {
            int index = steps.indexOf(step) + 1;
            return index < steps.size() ? steps.get(index) : null;
        }
    }

    record Region(String id, PositionTarget destination, TriggerVolume volume) {
        boolean contains(double x, double y, double z) {
            return volume == null ? destination.contains(x, y, z) : volume.contains(x, y, z);
        }
    }

    private static final String ARRIVAL = "tutorial-arrival";
    private static final Lesson LEGACY_INTRODUCTION = introduction("1", ArrivalPolicy.ENTER_AFTER_START);
    static final Lesson INTRODUCTION = introduction("2", ArrivalPolicy.ALREADY_INSIDE_OR_ENTER);
    private record LessonKey(String id, String version) {}

    private static final Map<LessonKey, Lesson> LESSONS = Map.of(
        new LessonKey(LEGACY_INTRODUCTION.id(), LEGACY_INTRODUCTION.version()), LEGACY_INTRODUCTION,
        new LessonKey(INTRODUCTION.id(), INTRODUCTION.version()), INTRODUCTION);

    private static Lesson introduction(String version, ArrivalPolicy policy) {
        return new Lesson("lobby-introduction", version, List.of(
            new Step("find-arrival", "veiled.tutorial.find_arrival", new EnterRegion(ARRIVAL, policy))));
    }

    static Lesson resolve(String id, String version) {
        return LESSONS.get(new LessonKey(id, version));
    }

    static Region region(MapDefinition map, EnterRegion requirement) {
        String id = requirement.id();
        var volume = map.spatial().triggerVolumes().stream().filter(value -> value.id().equals(id)).findFirst().orElse(null);
        NamedLocation location = map.spatial().locations().stream().filter(value -> value.id().equals(id)).findFirst().orElse(null);
        if (volume == null && location == null && ARRIVAL.equals(id)) return new Region(ARRIVAL, map.daySpawn().target(), null);
        if (volume == null || location == null || !volume.contains(location.target().x(), location.target().y(), location.target().z()))
            throw new IllegalArgumentException("Tutorial region requires a matching destination inside its volume: " + id);
        return new Region(volume.id(), location.target().target(), volume);
    }

    public static void validate(MapDefinition map) throws IOException {
        try {
            for (Lesson lesson : LESSONS.values()) {
                for (Step step : lesson.steps()) region(map, step.requirement());
            }
        } catch (IllegalArgumentException failure) {
            throw new IOException("Invalid lobby tutorial geometry", failure);
        }
    }
}
