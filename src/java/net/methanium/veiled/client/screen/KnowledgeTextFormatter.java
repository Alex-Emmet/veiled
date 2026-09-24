package net.methanium.veiled.client.screen;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.methanium.veiled.network.view.KnowledgeView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.game.MatchPhase;

public final class KnowledgeTextFormatter {
    private KnowledgeTextFormatter() {}

    public static Component format(PlayerGameView view, KnowledgeView entry) {
        var value = entry.value();
        return switch (value.type()) {
            case BOOLEAN -> Component.translatable(value.booleanValue() ? "knowledge.veiled.yes" : "knowledge.veiled.no");
            case INTEGER -> Component.literal(Integer.toString(value.integerValue()));
            case ROLE -> role(view, value.roleId());
            case PLAYER -> player(view, value.player());
            case PLAYERS -> join(value.players().stream().map(id -> player(view, id)).toList());
            case ROLES -> join(value.roleIds().stream().map(id -> role(view, id)).toList());
            case PLAYER_ROLE_PAIRS -> join(value.playerRoles().stream().map(pair -> Component.translatable(
                "knowledge.veiled.player_role", player(view, pair.player()), role(view, pair.roleId()))).toList());
            case CANDIDATE_ROLE -> value.candidateRole().noneInPlay()
                ? Component.translatable("knowledge.veiled.candidate.none")
                : Component.translatable("knowledge.veiled.candidate.role",
                    player(view, value.candidateRole().players().get(0)),
                    player(view, value.candidateRole().players().get(1)), role(view, value.candidateRole().roleId()));
            case TEAM -> Component.translatable("team.veiled." + value.roleId().toLowerCase(Locale.ROOT));
            case ARCHETYPE -> Component.translatable("archetype.veiled." + value.roleId().toLowerCase(Locale.ROOT));
            case TEXT -> Component.literal(value.textValue());
            case GRIMOIRE -> Component.translatable("knowledge.veiled.grimoire");
        };
    }

    public static Component formatTimed(PlayerGameView view, KnowledgeView entry) {
        return Component.translatable("knowledge.veiled.entry", timing(entry), format(view, entry));
    }

    public static Component timing(KnowledgeView entry) {
        return entry.phase() == MatchPhase.STARTING
            ? Component.translatable("knowledge.veiled.timing.starting")
            : Component.translatable("knowledge.veiled.timing.night", entry.round() + 1);
    }

    private static Component player(PlayerGameView view, UUID id) {
        return view.players().stream().filter(value -> value.id().equals(id)).findFirst()
            .<Component>map(value -> Component.literal(value.name()))
            .orElseGet(() -> Component.literal(id.toString()));
    }

    private static Component role(PlayerGameView view, String id) {
        return view.possibleRoles().stream().filter(value -> value.id().equals(id)).findFirst()
            .<Component>map(value -> Component.translatable(value.name()))
            .orElseGet(() -> Component.translatable("role.veiled." + id + ".name"));
    }

    private static Component join(List<? extends Component> components) {
        MutableComponent result = Component.empty();
        for (int index = 0; index < components.size(); index++) {
            if (index > 0) result.append(Component.literal(", "));
            result.append(components.get(index));
        }
        return result;
    }
}
