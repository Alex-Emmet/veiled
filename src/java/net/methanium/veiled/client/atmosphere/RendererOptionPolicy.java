package net.methanium.veiled.client.atmosphere;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class RendererOptionPolicy {
    public static Decision resolve(Map<String, Boolean> requested, Map<String, Integer> environment,
            Map<String, String> resourceFailures) {
        var macros = new HashMap<>(environment);
        requested.forEach((name, enabled) -> {
            if (enabled) macros.put(name, 1);
        });

        Map<String, String> disabled = new HashMap<>();
        RendererCapabilities.OPTIONS.forEach((name, requirement) -> {
            if (!Boolean.TRUE.equals(requested.get(name))) return;

            String failure = requirement.failure(macros, resourceFailures);
            if (failure != null) disabled.put(name, failure);
        });
        if (Boolean.TRUE.equals(requested.get("VEILED_LPV_REPLACE"))) {
            disabled.put("VEILED_LPV_REPLACE", "legacy LPV intensity replacement removed");
        }

        Map<String, Boolean> effective = new HashMap<>(requested);
        disabled.keySet().forEach(name -> effective.put(name, false));
        return new Decision(Map.copyOf(requested), Map.copyOf(effective), Map.copyOf(disabled));
    }

    public static Decision resolve(Map<String, Boolean> requested, Map<String, Integer> environment,
            Map<String, String> structuralFailures, Map<String, Integer> limits) {
        var failures = new HashMap<>(structuralFailures);
        var decision = resolve(requested, environment, failures);
        while (true) {
            var required = RendererResourceRequirements.evaluate(effectiveMacros(decision, environment));
            String field = exceededField(required, limits);
            if (field == null) return decision;

            String reason = limitFailure(field, required, limits);
            Decision reduced = null;
            for (String option : RendererResourceRequirements.DEGRADATION) {
                if (!Boolean.TRUE.equals(decision.effective().get(option))) continue;

                var candidateFailures = new HashMap<>(failures);
                candidateFailures.put(option, reason);
                var candidate = resolve(requested, environment, candidateFailures);
                int candidateRequired = RendererResourceRequirements.evaluate(effectiveMacros(candidate, environment)).get(field);
                if (candidateRequired >= required.get(field)) {
                    for (String alternative : RendererResourceRequirements.DEGRADATION) {
                        if (Boolean.TRUE.equals(candidate.effective().get(alternative))
                                && !Boolean.TRUE.equals(decision.effective().get(alternative))) {
                            candidateFailures.put(alternative, reason);
                        }
                    }
                    candidate = resolve(requested, environment, candidateFailures);
                    candidateRequired = RendererResourceRequirements.evaluate(effectiveMacros(candidate, environment)).get(field);
                }
                if (candidateRequired < required.get(field)) {
                    failures = candidateFailures;
                    reduced = candidate;
                    break;
                }
            }
            if (reduced == null) return decision;
            decision = reduced;
        }
    }

    public static String resourceFailure(Decision decision, Map<String, Integer> environment, Map<String, Integer> limits) {
        var required = RendererResourceRequirements.evaluate(effectiveMacros(decision, environment));
        String field = exceededField(required, limits);
        return field == null ? null : limitFailure(field, required, limits);
    }

    static Map<String, Integer> effectiveMacros(Decision decision, Map<String, Integer> environment) {
        var macros = new HashMap<>(environment);
        decision.effective().forEach((name, enabled) -> {
            if (enabled) macros.put(name, 1);
        });
        return macros;
    }

    public static List<String> activePasses(Decision decision, Map<String, Integer> environment) {
        var macros = effectiveMacros(decision, environment);
        return RendererCapabilities.SCHEDULE.stream()
            .filter(pass -> pass.getValue().failure(macros, decision.disabled()) == null)
            .map(Map.Entry::getKey).toList();
    }

    private static String limitFailure(String field, Map<String, Integer> required, Map<String, Integer> limits) {
        return "OpenGL " + field + ": " + limits.get(field) + " available, " + required.get(field) + " required";
    }

    private static String exceededField(Map<String, Integer> required, Map<String, Integer> limits) {
        for (var entry : required.entrySet()) {
            Integer available = limits.get(entry.getKey());
            if (available == null) throw new IllegalArgumentException("Missing resource limit " + entry.getKey());
            if (available < entry.getValue()) return entry.getKey();
        }
        return null;
    }

    static Requirement option(String name) {
        String unavailable = switch (name) {
            case "VEILED_HOST_BUILD" -> "requires the Veiled host bridge";
            case "IRIS_FEATURE_PER_BUFFER_BLENDING" -> "Iris per-buffer blending unavailable";
            case "IRIS_FEATURE_CUSTOM_IMAGES" -> "Iris custom images unavailable";
            case "IRIS_FEATURE_COMPUTE_SHADERS" -> "Iris compute shaders unavailable";
            case "LIGHT_GLARE" -> "light glare is disabled";
            default -> "requires " + name;
        };
        return (macros, failures) -> {
            if (macros.containsKey(name) || name.equals("VEILED_HOST_BUILD")) {
                String failure = failures.get(name);
                if (failure != null) return failure;
            }
            return macros.containsKey(name) ? null : unavailable;
        };
    }

    static Requirement minimum(String name, int required) {
        return (macros, failures) -> {
            int available = macros.getOrDefault(name, 0);
            if (available >= required) return null;

            return switch (name) {
                case "MAX_COLOR_BUFFERS" -> "Iris named color targets: " + available + " available, " + required + " required";
                case "REFLECTION_DEPTH" -> "reflection depth is zero";
                case "MC_GLSL_VERSION" -> "requires GLSL " + required;
                default -> "requires " + name + " >= " + required;
            };
        };
    }

    static Requirement all(Requirement... requirements) {
        return (macros, failures) -> {
            for (var requirement : requirements) {
                String failure = requirement.failure(macros, failures);
                if (failure != null) return failure;
            }
            return null;
        };
    }

    static Requirement any(Requirement... requirements) {
        return (macros, failures) -> {
            String failure = null;
            for (var requirement : requirements) {
                String reason = requirement.failure(macros, failures);
                if (reason == null) return null;
                if (failure == null) failure = reason;
            }
            return failure;
        };
    }

    static Requirement not(Requirement requirement, String reason) {
        return (macros, failures) -> requirement.failure(macros, failures) == null ? reason : null;
    }

    @FunctionalInterface
    interface Requirement {
        String failure(Map<String, Integer> macros, Map<String, String> resourceFailures);
    }

    public record Decision(Map<String, Boolean> requested, Map<String, Boolean> effective,
            Map<String, String> disabled) {
        public Map<String, String> apply(Map<String, String> overrides) {
            if (disabled.isEmpty()) return overrides;
            var corrected = new HashMap<>(overrides);
            disabled.keySet().forEach(option -> corrected.put(option, "false"));
            return corrected;
        }
    }

    private RendererOptionPolicy() {
    }
}
