package net.methanium.veiled.game.presentation;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import net.methanium.veiled.game.ability.AbilityRegistry;

public final class ActionPresentationRegistry {
    public static final String GENERIC = "generic";
    public static final String KILL = "kill";
    public static final String PROTECT = "protect";
    public static final String POISON = "poison";
    public static final String CURSE = "curse";
    public static final String INVESTIGATE = "investigate";
    public static final String GUESS = "guess";
    public static final String CHOOSE = "choose";

    private static final Map<String, String> BY_ABILITY = new HashMap<>();

    private ActionPresentationRegistry() {}

    public static void register(String abilityId, String presentationId) {
        Objects.requireNonNull(abilityId, "abilityId");
        Objects.requireNonNull(presentationId, "presentationId");
        AbilityRegistry.get(abilityId);
        if (!presentationId.matches("[a-z0-9_./-]+")) {
            throw new IllegalArgumentException("Invalid action presentation ID: " + presentationId);
        }
        String previous = BY_ABILITY.putIfAbsent(abilityId, presentationId);
        if (previous != null && !previous.equals(presentationId)) {
            throw new IllegalStateException("Ability " + abilityId + " already has presentation " + previous);
        }
    }

    public static String forAbility(String abilityId) {
        return BY_ABILITY.getOrDefault(abilityId, GENERIC);
    }
}
