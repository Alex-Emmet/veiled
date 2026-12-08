package net.methanium.veiled.gradle.renderer;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

public record ResourceRule(CapabilityPredicate when,
                           Map<String, Integer> replace,
                           Map<String, Integer> add,
                           Map<String, Integer> minimum) {
    public ResourceRule {
        replace = Map.copyOf(replace);
        add = Map.copyOf(add);
        minimum = Map.copyOf(minimum);
    }

    public void validate(Set<String> fields) {
        for (var quantities : java.util.List.of(replace, add, minimum)) {
            quantities.forEach((name, value) -> {
                if (!fields.contains(name)) {
                    throw new IllegalArgumentException("Unknown resource field " + name + " in rule " + when.expression());
                }
                if (value < 0) {
                    throw new IllegalArgumentException("Negative resource quantity " + name + "=" + value
                        + " in rule " + when.expression());
                }
            });
        }
    }

    public void apply(Map<String, Integer> macros,
                      Map<String, Integer> limits) {
        if (!when.test(macros)) return;
        limits.putAll(replace);
        add.forEach((name, value) ->
            limits.merge(name, value, Math::addExact));
        minimum.forEach((name, value) ->
            limits.merge(name, value, Math::max));
    }

    public String java() {
        return "new Rule(" + when.java() + ",\n            " + javaMap(replace) + ",\n            "
            + javaMap(add) + ",\n            " + javaMap(minimum) + ")";
    }

    private static String javaMap(Map<String, Integer> values) {
        return new TreeMap<>(values).entrySet().stream()
            .map(entry -> "Map.entry(\"" + entry.getKey() + "\", " + entry.getValue() + ")")
            .collect(Collectors.joining(", ", "Map.ofEntries(", ")"));
    }
}
