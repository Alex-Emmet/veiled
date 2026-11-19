package net.methanium.veiled.game.mechanics.ability.definition;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class AbilityRegistry {
    private static final Map<
        String,
        AbilityDefinition
    > DEFINITIONS = new LinkedHashMap<>();

    private AbilityRegistry() {}

    public static void register(
        AbilityDefinition definition
    ) {
        if (DEFINITIONS.putIfAbsent(
                definition.id(),
                definition
            ) != null) {
            throw new IllegalArgumentException(
                "Duplicate ability id "
                + definition.id()
            );
        }
    }

    public static AbilityDefinition get(
        String id
    ) {
        var value = DEFINITIONS.get(id);

        if (value == null) {
            throw new IllegalArgumentException(
                "Unknown ability " + id
            );
        }

        return value;
    }

    public static Collection<
        AbilityDefinition
    > all() {
        return Collections
            .unmodifiableCollection(
                DEFINITIONS.values()
            );
    }

    public static void initialize() {
        net.methanium.veiled.game.content.core.CoreContent.initialize();
    }
}
