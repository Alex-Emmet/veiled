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
    public static final String PICK_MASTER = "pick_master";
    public static final String NOMINATION_CANDIDATE = "nomination_candidate";
    public static final String MOONCHILD_CHOICE = "moonchild_choice";
    public static final String KLUTZ_CHOICE = "klutz_choice";

    private static final ActionPresentation GENERIC_PRESENTATION =
        new ActionPresentation(GENERIC);
    private static final Map<String, ActionPresentation> BY_ABILITY = new HashMap<>();
    private static final Map<String, ActionPresentation> BY_ID = new HashMap<>();

    private ActionPresentationRegistry() {}

    public static void register(String abilityId, String presentationId) {
        register(abilityId, new ActionPresentation(presentationId));
    }

    public static void register(String abilityId, ActionPresentation presentation) {
        AbilityRegistry.get(abilityId);
        registerPresentation(abilityId, presentation);
    }

    public static void registerCollective(String decisionId, String presentationId) {
        registerPresentation(decisionId, new ActionPresentation(presentationId));
    }

    private static void registerPresentation(String abilityId, ActionPresentation presentation) {
        Objects.requireNonNull(abilityId, "abilityId");
        Objects.requireNonNull(presentation, "presentation");
        ActionPresentation existing = BY_ID.putIfAbsent(presentation.id(), presentation);
        if (existing != null && !existing.equals(presentation)) {
            throw new IllegalStateException("Conflicting action presentation " + presentation.id());
        }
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
    public static ActionPresentation byId(String id) { return BY_ID.getOrDefault(id, GENERIC_PRESENTATION); }
}
