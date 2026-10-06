package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.methanium.veiled.text.GameTerm;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.information.InformationPresentations;
import net.methanium.veiled.network.view.BookReferenceView;
import net.methanium.veiled.network.view.KnowledgeView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.minecraft.network.chat.Component;

final class KnowledgeSentenceFormatter {
    private KnowledgeSentenceFormatter() {}

    static List<LetterParagraph> format(BookReferenceView reference, PlayerGameView game, List<KnowledgeView> entries) {
        var remaining = new ArrayList<>(entries);
        List<LetterParagraph> paragraphs = new ArrayList<>();
        while (!remaining.isEmpty()) {
            var entry = remaining.removeFirst();
            var presentation = InformationPresentations.require(entry.source());
            boolean history = entry.phase() != MatchPhase.STARTING && supportsHistory(presentation);
            if (!history) {
                paragraphs.addAll(format(reference, game, entry));
                continue;
            }
            var claims = new ArrayList<KnowledgeView>();
            claims.add(entry);
            for (var candidate : remaining) {
                if (candidate.source().equals(entry.source()) && candidate.phase() != MatchPhase.STARTING) claims.add(candidate);
            }
            remaining.removeAll(claims);
            if (claims.size() == 1) {
                paragraphs.addAll(format(reference, game, entry));
                continue;
            }
            claims.sort(Comparator.comparingInt(KnowledgeView::round));
            var heading = sentence("history." + presentation.sentenceKey() + ".heading", Map.of());
            paragraphs.add(new LetterParagraph(heading.spans(), 1));
            for (int index = 0; index < claims.size(); index++) {
                for (var row : format(reference, game, claims.get(index), true)) {
                    paragraphs.add(new LetterParagraph(row.spans(), index + 1 < claims.size() ? 1 : 2));
                }
            }
        }
        return List.copyOf(paragraphs);
    }

    static List<LetterParagraph> format(BookReferenceView reference, PlayerGameView game, KnowledgeView entry) {
        return format(reference, game, entry, false);
    }

    private static List<LetterParagraph> format(BookReferenceView reference, PlayerGameView game, KnowledgeView entry, boolean compact) {
        var value = entry.value();
        var presentation = InformationPresentations.require(entry.source());
        if (value.type() != presentation.valueType()) {
            throw new IllegalArgumentException(entry.source() + " expected " + presentation.valueType() + ", got " + value.type());
        }
        Map<String, LetterSpan> args = new HashMap<>();
        if (entry.source().equals("snitch_safe_claims") || entry.source().equals("snitch_identity")) {
            args.put("snitch", LetterText.role(reference, "snitch"));
        }
        if (entry.source().equals("provocateur_registration_report")) args.put("provocateur", LetterText.role(reference, "provocateur"));
        args.put("night", LetterText.number(entry.round() + 1));
        args.put("timing", LetterSpan.text(Component.translatable("letter.veiled.info.timing."
            + presentation.deliveryTiming().name().toLowerCase(java.util.Locale.ROOT), entry.round() + 1)));
        var subjects = entry.subject().players();
        if (presentation.usesTargetPlayer() && subjects.size() == 1) {
            args.put("player", LetterText.player(game, subjects.getFirst()));
        }
        for (int index = 0; index < subjects.size(); index++) {
            args.put("player_" + (index + 1), LetterText.player(game, subjects.get(index)));
        }
        if (subjects.size() == 2) {
            args.put("first", LetterText.player(game, subjects.get(0)));
            args.put("second", LetterText.player(game, subjects.get(1)));
        }
        String key = compact ? "history." + presentation.sentenceKey() + ".row" : presentation.sentenceKey();
        switch (presentation.kind()) {
            case PLAYER -> args.put("player", LetterText.player(game, value.player()));
            case PLAYER_TRIPLE -> {
                if (value.players().size() != 3) throw new IllegalArgumentException("Reading requires three players");
                args.put("first", LetterText.player(game, value.players().get(0)));
                args.put("second", LetterText.player(game, value.players().get(1)));
                args.put("third", LetterText.player(game, value.players().get(2)));
            }
            case COUNT_SENTENCE -> key += "." + value.integerValue();
            case ROLE -> {
                args.put("role", LetterText.role(reference, value.roleId()));
            }
            case CANDIDATE_ROLE -> {
                var candidate = value.candidateRole();
                if (candidate.noMatchingRegistration()) {
                    key = "candidate_none";
                    args.put("archetype", LetterText.archetype(presentation.candidateArchetype().name()));
                } else {
                    if (candidate.players().size() != 2) throw new IllegalArgumentException("Candidate reading requires two players");
                    args.put("first", LetterText.player(game, candidate.players().get(0)));
                    args.put("second", LetterText.player(game, candidate.players().get(1)));
                    args.put("role", LetterText.role(reference, candidate.roleId()));
                }
            }
            case INTEGER -> {
                args.put("value", LetterText.number(value.integerValue()));
            }
            case PLAYER_ROLE_PAIRS -> {
                return value.playerRoles().stream().map(pair -> {
                    var pairArgs = new HashMap<>(args);
                    pairArgs.put("player", LetterText.player(game, pair.player()));
                    pairArgs.put("role", LetterText.role(reference, pair.roleId()));
                    return sentence(presentation.sentenceKey(), pairArgs);
                }).toList();
            }
            case ROLE_LIST -> {
                if (value.roleIds().isEmpty()) return List.of(sentence(key + ".none", args));
                if (value.roleIds().size() > 1) {
                    String joinKey = "letter.veiled.info." + presentation.sentenceKey() + ".join";
                    if (!net.minecraft.locale.Language.getInstance().has(joinKey + ".pair")) joinKey = "letter.veiled.list.join";
                    return List.of(LetterTextTemplate.translatedList("letter.veiled.info." + key + ".plural",
                        value.roleIds().stream().map(id -> LetterText.role(reference, id)).toList(), joinKey, args));
                }
                args.put("role", LetterText.role(reference, value.roleIds().getFirst()));
            }
            case BOOLEAN -> key += value.booleanValue() ? ".yes" : ".no";
            case ROLE_PAIR -> {
                if (value.roleIds().size() != 2) throw new IllegalArgumentException("Reading requires two roles");
                args.put("first_role", LetterText.role(reference, value.roleIds().get(0)));
                args.put("second_role", LetterText.role(reference, value.roleIds().get(1)));
            }
            case PLAYER_PAIR -> {
                if (value.players().size() != 2) throw new IllegalArgumentException("Reading requires two players");
                args.put("first", LetterText.player(game, value.players().get(0)));
                args.put("second", LetterText.player(game, value.players().get(1)));
            }
            case GRIMOIRE -> {
                var spans = new ArrayList<>(sentence(key, args).spans());
                spans.add(LetterSpan.text(Component.literal(" ")));
                spans.add(new LetterSpan(RoleBookTermStyle.style(GameTerm.GRIMOIRE, Component.translatable("ui.veiled.open_grimoire"),
                    Component.translatable("tooltip.veiled.grimoire.open")),
                    new LetterAction.OpenGrimoire(value.grimoire())));
                return List.of(new LetterParagraph(spans));
            }
            case RECEIVED_INFORMATION -> {
                var received = value.receivedInformation();
                args.put("player", LetterText.player(game, received.recipient()));
                var originalPresentation = net.methanium.veiled.game.information.InformationPresentations
                    .require(received.sourceId());
                args.put("source", LetterSpan.text(Component.translatable(
                    originalPresentation.sourceLabelTranslationKey())));
                var originalSubjects = received.originalSubject().players();
                if (!originalSubjects.isEmpty()) {
                    args.put("subject", playerListSpan(game, originalSubjects));
                    key = "provocateur_received_information.subject";
                } else {
                    key = "provocateur_received_information";
                }
                var spans = new ArrayList<>(sentence(key, args).spans());
                spans.addAll(receivedValueSpans(reference, game, received.deliveredValue()));
                return List.of(new LetterParagraph(spans));
            }
        }
        return List.of(sentence(key, args));
    }

    private static List<LetterSpan> receivedValueSpans(BookReferenceView reference, PlayerGameView game,
            net.methanium.veiled.game.information.InformationValue value) {
        return switch (value.type()) {
            case BOOLEAN -> List.of(LetterSpan.text(Component.translatable(Boolean.TRUE.equals(value.booleanValue())
                ? "knowledge.veiled.yes" : "knowledge.veiled.no")));
            case INTEGER -> List.of(LetterText.number(value.integerValue()));
            case TEXT -> List.of(LetterText.raw(value.textValue()));
            case ROLE -> List.of(LetterText.role(reference, value.roleId()));
            case TEAM -> List.of(LetterSpan.text(Component.translatable("team.veiled." + value.roleId().toLowerCase(Locale.ROOT))));
            case ARCHETYPE -> List.of(LetterText.archetype(value.roleId()));
            case PLAYER -> List.of(LetterText.player(game, value.player()));
            case PLAYERS -> joinSpans(value.players().stream().map(player -> List.of(LetterText.player(game, player))).toList());
            case ROLES -> joinSpans(value.roleIds().stream().map(role -> List.of(LetterText.role(reference, role))).toList());
            case PLAYER_ROLE_PAIRS -> playerRolePairSpans(reference, game, value.playerRoles());
            case CANDIDATE_ROLE -> candidateRoleSpans(reference, game, value.candidateRole());
            case GRIMOIRE -> List.of(new LetterSpan(RoleBookTermStyle.style(GameTerm.GRIMOIRE,
                Component.translatable("ui.veiled.open_grimoire"), Component.translatable("tooltip.veiled.grimoire.open")),
                new LetterAction.OpenGrimoire(value.grimoire())));
            case RECEIVED_INFORMATION -> throw new IllegalArgumentException("Nested received information is not supported");
        };
    }

    private static boolean supportsHistory(
            net.methanium.veiled.game.information.InformationPresentation presentation) {
        String heading = "letter.veiled.info.history." + presentation.sentenceKey() + ".heading";
        String row = "letter.veiled.info.history." + presentation.sentenceKey() + ".row";
        var language = net.minecraft.locale.Language.getInstance();
        return language.has(heading) && language.has(row);
    }

    private static List<LetterSpan> joinSpans(List<List<LetterSpan>> values) {
        if (values.isEmpty()) return List.of();
        var result = new ArrayList<LetterSpan>();
        for (int index = 0; index < values.size(); index++) {
            if (index > 0) {
                String key = values.size() == 2 ? "letter.veiled.list.join.pair"
                    : index + 1 == values.size() ? "letter.veiled.list.join.last" : "letter.veiled.list.join.middle";
                result.add(LetterSpan.text(Component.translatable(key)));
            }
            result.addAll(values.get(index));
        }
        return List.copyOf(result);
    }

    private static LetterSpan playerListSpan(PlayerGameView game, List<java.util.UUID> players) {
        var component = Component.empty();
        var rows = players.stream().map(player -> List.of(LetterText.player(game, player))).toList();
        for (LetterSpan span : joinSpans(rows)) component.append(span.text());
        return LetterSpan.text(component);
    }

    private static List<LetterSpan> playerRolePairSpans(BookReferenceView reference, PlayerGameView game,
            List<net.methanium.veiled.game.information.PlayerRoleValue> pairs) {
        var rows = pairs.stream().map(pair -> LetterTextTemplate.translated(
            "letter.veiled.info.received_value.player_role", Map.of("player", LetterText.player(game, pair.player()),
                "role", LetterText.role(reference, pair.roleId()))).spans()).toList();
        return joinSpans(rows);
    }

    private static List<LetterSpan> candidateRoleSpans(BookReferenceView reference, PlayerGameView game,
            net.methanium.veiled.game.information.CandidateRoleValue candidate) {
        if (candidate.noMatchingRegistration()) return List.of(LetterSpan.text(Component.translatable(
            "letter.veiled.info.received_value.candidate_none")));
        return LetterTextTemplate.translated("letter.veiled.info.received_value.candidate_role", Map.of(
            "first", LetterText.player(game, candidate.players().get(0)),
            "second", LetterText.player(game, candidate.players().get(1)),
            "role", LetterText.role(reference, candidate.roleId()))).spans();
    }

    private static LetterParagraph sentence(String key, Map<String, LetterSpan> args) {
        return LetterTextTemplate.translated("letter.veiled.info." + key, args);
    }
}
