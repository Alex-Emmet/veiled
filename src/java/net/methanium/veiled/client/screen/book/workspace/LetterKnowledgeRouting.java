package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.screen.*;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;

final class LetterKnowledgeRouting {
    enum Group { INITIAL, DAILY, TEAM, LUNATIC_IDENTITIES, SAFE_CLAIMS, PROSECUTOR, HYDRA_REVEAL }

    private LetterKnowledgeRouting() {}

    static Group classify(KnowledgeView entry) {
        return switch (entry.source()) {
            case "instigator_safe_claims", "snitch_safe_claims" -> Group.SAFE_CLAIMS;
            case "snitch_identity", "godfather_info" -> Group.TEAM;
            case "lunatic_identity" -> Group.LUNATIC_IDENTITIES;
            case "prosecutor_target" -> Group.PROSECUTOR;
            case "hydra_execution_reveal" -> Group.HYDRA_REVEAL;
            default -> entry.phase() == MatchPhase.STARTING ? Group.INITIAL : Group.DAILY;
        };
    }

    static Map<Group, List<KnowledgeView>> partition(List<KnowledgeView> knowledge) {
        Map<Group, List<KnowledgeView>> groups = new EnumMap<>(Group.class);
        for (var group : Group.values()) groups.put(group, new ArrayList<>());
        for (var entry : knowledge) groups.get(classify(entry)).add(entry);
        groups.replaceAll((group, entries) -> List.copyOf(entries));
        return Map.copyOf(groups);
    }
}
