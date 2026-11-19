package net.methanium.veiled.presentation.journal.analysis;

import net.methanium.veiled.presentation.journal.render.*;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.content.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.history.role.PlayerInitialState;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;

final class NarrativeSourceLabeler {
    private final ContentCatalog content;
    private final Map<UUID, PlayerInitialState> initialPlayers;
    private final JournalFormatter format;

    NarrativeSourceLabeler(ContentCatalog content, List<PlayerInitialState> players, JournalFormatter format) {
        this.content = content;
        this.format = format;
        initialPlayers = players.stream().collect(Collectors.toMap(PlayerInitialState::player, Function.identity()));
    }

    String information(UUID recipient, String abilityId) {
        if (abilityId == null) return "recorded role information";
        if (abilityId.startsWith("collector_copy/")) return "Collector copy of " + information(recipient, abilityId.substring("collector_copy/".length()));
        var player = initialPlayers.get(recipient);
        if (player != null) {
            var apparent = content.role(player.apparentRole().roleId());
            if (apparent.abilityIds().contains(abilityId)) {
                boolean differs = !player.actualRole().roleId().equals(apparent.id());
                return informationLabel(differs ? "apparent " : "", apparent, abilityId);
            }
            var actual = content.role(player.actualRole().roleId());
            if (actual.abilityIds().contains(abilityId)) return informationLabel("", actual, abilityId);
        }
        var owners = content.allRoles().stream().filter(role -> role.abilityIds().contains(abilityId)).toList();
        if (owners.size() == 1) return informationLabel("", owners.getFirst(), abilityId);
        if (!owners.isEmpty() && owners.stream().allMatch(role -> role.archetype() == owners.getFirst().archetype()))
            return format.archetype(owners.getFirst().archetype()) + " " + informationKind(abilityId);
        var presentation = net.methanium.veiled.game.knowledge.information.value.InformationPresentations.all().get(abilityId);
        if (presentation != null) return EnglishCatalog.text(presentation.sourceLabelTranslationKey()) + " " + informationKind(abilityId);
        return "recorded role information";
    }

    private String informationLabel(String prefix, RoleDefinition role, String abilityId) {
        return prefix + format.role(role.id()) + " " + informationKind(abilityId);
    }

    private String informationKind(String abilityId) {
        if (!content.abilities().containsKey(abilityId)) return "information";
        return switch (content.ability(abilityId).trigger()) {
            case START_OF_GAME -> "starting information";
            case EACH_NIGHT -> "nightly information";
            case ON_DEATH -> "death information";
            default -> "information";
        };
    }

    String effect(String abilityId) {
        String abilityName = EnglishCatalog.abilityName(abilityId);
        var owners = content.allRoles().stream().filter(role -> role.abilityIds().contains(abilityId)).toList();
        return owners.size() == 1 ? format.role(owners.getFirst().id()) + " ability " + abilityName : abilityName;
    }
}
