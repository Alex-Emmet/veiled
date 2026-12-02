package net.methanium.veiled.client.onboarding.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record OnboardingCatalog(Map<String, Topic> topics, Map<String, String> clipCoverage) {
    public enum PracticePolicy { PRESENTATION_OR_DISMISSAL, LOCAL_NAVIGATION_MAY_SUPPRESS }
    public enum PracticeEvidence { NONE, DESTINATION_VISIBLE, LOCAL_DRAFT_CHANGED, SERVER_DECISION_OBSERVED }

    public record Topic(String id, int version, PracticePolicy practicePolicy, PracticeEvidence practiceEvidence) {
        public Topic {
            validateId(id);
            if (version < 1) throw new IllegalArgumentException("Invalid onboarding topic version");
            Objects.requireNonNull(practicePolicy);
            Objects.requireNonNull(practiceEvidence);
        }
    }

    public OnboardingCatalog {
        topics = Map.copyOf(topics);
        clipCoverage = Map.copyOf(clipCoverage);
        for (var topic : topics.entrySet()) {
            if (!topic.getKey().equals(topic.getValue().id()) || !topic.getKey().equals(clipCoverage.get(topic.getKey()))) {
                throw new IllegalArgumentException("Invalid canonical onboarding clip");
            }
        }
        for (var clip : clipCoverage.entrySet()) {
            validateId(clip.getKey());
            if (!topics.containsKey(clip.getValue())) throw new IllegalArgumentException("Unknown onboarding coverage topic");
        }
    }

    public static OnboardingCatalog create(Map<String, Topic> topics, Map<String, String> aliases) {
        var coverage = new LinkedHashMap<String, String>();
        topics.keySet().forEach(id -> coverage.put(id, id));
        for (var alias : aliases.entrySet()) {
            if (coverage.putIfAbsent(alias.getKey(), alias.getValue()) != null) throw new IllegalArgumentException("Duplicate onboarding clip");
        }
        return new OnboardingCatalog(topics, coverage);
    }

    public Topic topicForClip(String clip) {
        String id = clipCoverage.get(clip);
        return id == null ? null : topics.get(id);
    }

    private static void validateId(String id) {
        if (id == null || !id.matches("[a-z_]+(?:\\.[a-z_]+)+")) throw new IllegalArgumentException("Invalid onboarding ID");
    }
}
