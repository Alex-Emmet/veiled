package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.text.GameTerm;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.information.InformationPresentation.SentenceKind;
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
            boolean history = entry.phase() != MatchPhase.STARTING
                && (presentation.deliveryTiming() == DeliveryTiming.NEXT_MORNING || presentation.kind() == SentenceKind.GRIMOIRE);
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
                args.put("ability", LetterSpan.text(Component.translatable("ability.veiled."
                    + received.sourceAbilityId() + ".name")));
                var originalSubject = received.originalSubject().players();
                args.put("subject", originalSubject.isEmpty() ? LetterSpan.text(Component.translatable("letter.veiled.info.subject.none"))
                    : LetterText.player(game, originalSubject.getFirst()));
                args.put("value", receivedValue(reference, game, received.deliveredValue()));
            }
        }
        return List.of(sentence(key, args));
    }

    private static LetterSpan receivedValue(BookReferenceView reference, PlayerGameView game,
            net.methanium.veiled.game.information.InformationValue value) {
        return switch (value.type()) {
            case BOOLEAN -> LetterSpan.text(Component.literal(Boolean.TRUE.equals(value.booleanValue()) ? "YES" : "NO"));
            case INTEGER -> LetterText.number(value.integerValue());
            case ROLE -> LetterText.role(reference, value.roleId());
            case TEAM -> LetterSpan.text(Component.translatable("team.veiled." + value.roleId().toLowerCase(java.util.Locale.ROOT)));
            case ARCHETYPE -> LetterText.archetype(value.roleId());
            case PLAYER -> LetterText.player(game, value.player());
            case TEXT -> LetterSpan.text(Component.literal(value.textValue()));
            default -> LetterSpan.text(Component.literal(value.toString()));
        };
    }

    private static LetterParagraph sentence(String key, Map<String, LetterSpan> args) {
        return LetterTextTemplate.translated("letter.veiled.info." + key, args);
    }
}
