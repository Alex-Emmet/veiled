package net.methanium.veiled.config.validation;

import net.methanium.veiled.config.model.WaitingConfig;

import java.util.ArrayList;
import java.util.List;

public final class ConfigValidator {
    private ConfigValidator() {}

    public static void validate(WaitingConfig waiting) {
        List<String> errors = errors(waiting);
        if (!errors.isEmpty()) throw new IllegalArgumentException(String.join("\n", errors));
    }

    public static List<String> errors(WaitingConfig waiting) {
        if (waiting == null) return List.of("Waiting configuration is missing");
        List<String> errors = new ArrayList<>();
        if (waiting.mapId() != null && waiting.mapId().isBlank()) errors.add("Map ID cannot be blank");
        if (waiting.roster() == null) errors.add("Roster configuration is missing");
        return List.copyOf(errors);
    }
}
