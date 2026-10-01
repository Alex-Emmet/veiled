package net.methanium.veiled.journal;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import net.methanium.veiled.game.information.InformationSubject;
import net.methanium.veiled.game.information.InformationValue;

final class JournalKnowledgePresentations {
    private final Map<String, BiFunction<InformationSubject, InformationValue, String>> presentations;

    JournalKnowledgePresentations(JournalFormatter format) {
        BiFunction<InformationSubject, InformationValue, String> safeClaims = (subject, value) ->
            JournalFormatter.join(value.roleIds().stream().map(id -> "the " + format.role(id)).toList())
                + (value.roleIds().size() == 1 ? " was" : " were") + " not selected for this game";
        presentations = Map.ofEntries(
            Map.entry("instigator_safe_claims", safeClaims),
            Map.entry("snitch_safe_claims", (subject, value) -> value.type() == net.methanium.veiled.game.information.InformationValueType.PLAYER
                ? "information identifying " + format.player(value.player()) + " as the Snitch" : safeClaims.apply(subject, value)),
            Map.entry("steward_info", (subject, value) -> format.player(value.player()) + " registers as Good"),
            Map.entry("knight_info", (subject, value) -> "neither " + format.player(value.players().get(0)) + " nor "
                + format.player(value.players().get(1)) + " registers as an Instigator"),
            Map.entry("noble_info", (subject, value) -> "exactly one of " + format.players(value.players()) + " registers as Evil"),
            Map.entry("shugenja_info", (subject, value) -> "the nearest player who registers as Evil is "
                + (value.booleanValue() ? "clockwise" : "anticlockwise") + " from the observer"),
            Map.entry("seamstress_info", (subject, value) -> format.players(subject.players()) + " register as "
                + (value.booleanValue() ? "the same team" : "different teams")),
            Map.entry("chambermaid_info", (subject, value) -> chambermaid(format, subject.players(), value.integerValue())),
            Map.entry("nightwatchman_info", (subject, value) -> "information identifying " + format.player(value.player()) + " as the Nightwatchman")
        );
    }

    String render(String source, InformationSubject subject, InformationValue value) {
        var presentation = presentations.get(source);
        return presentation == null ? null : presentation.apply(subject, value);
    }

    private static String chambermaid(JournalFormatter format, List<UUID> players, int count) {
        String first = format.player(players.get(0));
        String second = format.player(players.get(1));
        return switch (count) {
            case 0 -> "neither " + first + " nor " + second + " selected an active night ability";
            case 1 -> "exactly one of " + first + " and " + second + " selected an active night ability";
            case 2 -> "both " + first + " and " + second + " selected an active night ability";
            default -> throw new IllegalArgumentException("Invalid Chambermaid count");
        };
    }
}
