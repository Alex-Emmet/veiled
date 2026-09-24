package net.methanium.veiled.game.information;

import java.util.List;
import java.util.Map;

public final class GrimoireProjections {
    private GrimoireProjections() {}

    private static final Map<String, List<GrimoireMark>> BY_ABILITY = Map.ofEntries(
        Map.entry("poisoner_poison", List.of(GrimoireMark.status("poisoned"))),
        Map.entry("witch_curse", List.of(GrimoireMark.status("witch_curse"))),
        Map.entry("vote_curse_choose", List.of(GrimoireMark.status("vote_curse"))),
        Map.entry("monk_protect", List.of(GrimoireMark.protectedPlayer())),
        Map.entry("imp_kill", List.of(GrimoireMark.murderTarget())),
        Map.entry("shabaloth_kill", List.of(GrimoireMark.murderTarget())),
        Map.entry("po_kill", List.of(GrimoireMark.murderTarget())),
        Map.entry("greater_imp_kill", List.of(GrimoireMark.murderTarget())),
        Map.entry("godfather_kill", List.of(GrimoireMark.murderTarget())),
        Map.entry("assassin_kill", List.of(GrimoireMark.murderTarget()))
    );

    public static List<GrimoireMark> forAbility(String abilityId) {
        return BY_ABILITY.getOrDefault(abilityId, List.of());
    }
}
