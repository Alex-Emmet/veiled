package net.methanium.veiled.game.content.role.definition;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

public final class RoleRegistry {
    private static final Map<
        String,
        RoleDefinition
    > ROLES = new LinkedHashMap<>();

    private RoleRegistry() {}

    public static void register(
        RoleDefinition role
    ) {
        if (ROLES.putIfAbsent(
                role.id(),
                role
            ) != null) {
            throw new IllegalArgumentException(
                "Duplicate role id " + role.id()
            );
        }
    }

    public static Collection<RoleDefinition> all() {
        return Collections.unmodifiableCollection(
            ROLES.values()
        );
    }

    public static RoleDefinition get(String id) {
        var role = ROLES.get(id);

        if (role == null) {
            throw new IllegalArgumentException(
                "Unknown role " + id
            );
        }

        return role;
    }

    public static Optional<RoleDefinition> find(String id) {
        return Optional.ofNullable(ROLES.get(id));
    }

    public static void initialize() {
        net.methanium.veiled.game.content.core.CoreContent.initialize();
    }
}
