package net.methanium.veiled.gradle.renderer;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public record CapabilityPredicate(String expression, String java, Predicate<Map<String, Integer>> evaluate) {
    public boolean test(Map<String, Integer> macros) {
        return evaluate.test(macros);
    }

    public static CapabilityPredicate option(String name) {
        return new CapabilityPredicate("defined(" + name + ")", "option(\"" + name + "\")",
            macros -> macros.containsKey(name));
    }

    public static CapabilityPredicate minimum(String name, int required) {
        return new CapabilityPredicate(name + " >= " + required, "minimum(\"" + name + "\", " + required + ")",
            macros -> macros.getOrDefault(name, 0) >= required);
    }

    public static CapabilityPredicate all(CapabilityPredicate... predicates) {
        List<CapabilityPredicate> conditions = List.copyOf(Arrays.asList(predicates));
        return new CapabilityPredicate(
            conditions.stream().map(CapabilityPredicate::expression).collect(Collectors.joining(" && ")),
            conditions.stream().map(CapabilityPredicate::java).collect(Collectors.joining(", ", "all(", ")")),
            macros -> conditions.stream().allMatch(condition -> condition.test(macros)));
    }

    public static CapabilityPredicate any(CapabilityPredicate... predicates) {
        List<CapabilityPredicate> conditions = List.copyOf(Arrays.asList(predicates));
        return new CapabilityPredicate(
            conditions.stream().map(CapabilityPredicate::expression).collect(Collectors.joining(" || ", "(", ")")),
            conditions.stream().map(CapabilityPredicate::java).collect(Collectors.joining(", ", "any(", ")")),
            macros -> conditions.stream().anyMatch(condition -> condition.test(macros)));
    }

    public CapabilityPredicate negate(String reason) {
        return new CapabilityPredicate("!(" + expression + ")", "not(" + java + ", \"" + reason + "\")",
            macros -> !test(macros));
    }
}
