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
        int round = entry.round() + 1;
        return switch (timingKind(entry.phase())) {
            case STARTING -> Component.translatable("knowledge.veiled.timing.starting");
            case MORNING -> Component.translatable("knowledge.veiled.timing.morning", round);
            case DAY -> Component.translatable("knowledge.veiled.timing.day", round);
            case MEETING -> Component.translatable("knowledge.veiled.timing.meeting", round);
            case RETURN_HOME -> Component.translatable("knowledge.veiled.timing.return_home", round);
            case NIGHT -> Component.translatable("knowledge.veiled.timing.night", round);
            case GAME_END -> Component.translatable("knowledge.veiled.timing.game_end");
        };
    }

    static TimingKind timingKind(MatchPhase phase) {
        return switch (phase) {
            case STARTING -> TimingKind.STARTING;
            case MORNING -> TimingKind.MORNING;
            case FREE_DAY -> TimingKind.DAY;
            case MEETING -> TimingKind.MEETING;
            case RETURN_HOME -> TimingKind.RETURN_HOME;
            case NIGHT_SELECTION, NIGHT_RESOLUTION -> TimingKind.NIGHT;
            case GAME_END -> TimingKind.GAME_END;
        };
    }

    enum TimingKind { STARTING, MORNING, DAY, MEETING, RETURN_HOME, NIGHT, GAME_END }

    private static Component player(PlayerGameView view, UUID id) {
        return view.players().stream().filter(value -> value.id().equals(id)).findFirst()
            .<Component>map(value -> Component.literal(value.name()))
            .orElseGet(() -> Component.literal(id.toString()));
    }

    private static Component role(PlayerGameView view, String id) {
        return view.roleGuide().stream().map(net.methanium.veiled.network.view.RoleGuideEntryView::role).toList().stream().filter(value -> value.id().equals(id)).findFirst()
            .<Component>map(net.methanium.veiled.client.VeiledRoleText::roleName)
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
