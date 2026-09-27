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
    public static final String PICK_MASTER = "pick_master";
    public static final String PLAYER_TARGET = "player_target";
    public static final String NOMINATION_CANDIDATE = "nomination_candidate";
    public static final String MOONCHILD_CHOICE = "moonchild_choice";

    private static final ActionPresentation GENERIC_PRESENTATION =
        new ActionPresentation(GENERIC);
    private static final Map<String, ActionPresentation> BY_ABILITY = new HashMap<>();

    private ActionPresentationRegistry() {}

    public static void register(String abilityId, String presentationId) {
        register(abilityId, new ActionPresentation(presentationId));
    }

    public static void register(String abilityId, ActionPresentation presentation) {
        Objects.requireNonNull(abilityId, "abilityId");
        Objects.requireNonNull(presentation, "presentation");
        AbilityRegistry.get(abilityId);
        if (!presentation.id().matches("[a-z0-9_./-]+")) {
            throw new IllegalArgumentException("Invalid action presentation ID: " + presentation.id());
        }
        ActionPresentation previous = BY_ABILITY.putIfAbsent(abilityId, presentation);
        if (previous != null && !previous.equals(presentation)) {
            throw new IllegalStateException("Ability " + abilityId + " already has presentation " + previous.id());
        }
    }

    public static ActionPresentation forAbility(String abilityId) {
        return BY_ABILITY.getOrDefault(abilityId, GENERIC_PRESENTATION);
    }

    public static String presentationIdForAbility(String abilityId) {
        return forAbility(abilityId).id();
    }
}
