package net.methanium.veiled.client.screen.book.reference;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.game.session.state.MatchPhase;

public final class KnowledgeTextFormatter {
    private KnowledgeTextFormatter() {}

    public static Component format(PlayerGameView view, KnowledgeView entry) {
        return format(KnowledgeTextContext.live(view), entry);
    }

    public static Component format(KnowledgeTextContext context, KnowledgeView entry) {
        return KnowledgePresentations.render(context, entry);
    }

    public static Component formatValue(PlayerGameView view, KnowledgeView entry) {
        return formatValue(KnowledgeTextContext.live(view), entry);
    }

    public static Component formatValue(KnowledgeTextContext view, KnowledgeView entry) {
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
            case CANDIDATE_ROLE -> value.candidateRole().noMatchingRegistration()
                ? Component.translatable("knowledge.veiled.candidate.none")
                : Component.translatable("knowledge.veiled.candidate.role",
                    player(view, value.candidateRole().players().get(0)),
                    player(view, value.candidateRole().players().get(1)), role(view, value.candidateRole().roleId()));
            case TEAM -> Component.translatable("team.veiled." + value.roleId().toLowerCase(Locale.ROOT));
            case ARCHETYPE -> Component.translatable("archetype.veiled." + value.roleId().toLowerCase(Locale.ROOT));
            case TEXT -> Component.literal(value.textValue());
            case GRIMOIRE -> Component.translatable("ui.veiled.grimoire");
            case RECEIVED_INFORMATION -> Component.translatable("knowledge.veiled.received_information");
        };
    }


    public static Component timing(KnowledgeView entry) {
        int round = net.methanium.veiled.game.history.query.HistoryTiming.displayRound(entry.round(), entry.phase());
        return switch (timingKind(entry.phase())) {
            case STARTING -> Component.translatable("timing.veiled.start");
            case MORNING -> Component.translatable("knowledge.veiled.timing.morning", round);
            case DAY -> Component.translatable("time.veiled.day", round);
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

    public static Component player(PlayerGameView view, UUID id) {
        return player(KnowledgeTextContext.live(view), id);
    }

    static Component role(PlayerGameView view, String id) {
        return role(KnowledgeTextContext.live(view), id);
    }

    static Component player(KnowledgeTextContext context, UUID id) {
        return context.player(id);
    }

    static Component role(KnowledgeTextContext context, String id) {
        return context.role(id);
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
