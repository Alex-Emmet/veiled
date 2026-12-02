package net.methanium.veiled.presentation.journal.render;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import net.methanium.veiled.presentation.recap.MatchRecapProjector.RowConsumer;
import net.methanium.veiled.presentation.recap.MatchRecapProjector.Timeline;
import net.methanium.veiled.presentation.recap.model.*;

/** Formats the same immutable messages used by the recap screen, without Minecraft components. */
public final class RecapJournalRenderer {
    private record TextContext(Map<UUID, String> players, Map<String, String> roles) {}
    public String render(MatchRecap recap) {
        var result = new StringBuilder();
        try {
            write(recap, sink -> {
                for (var row : recap.rows()) sink.accept(row);
            }, result);
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        return result.toString();
    }

    public void write(MatchRecap recap, Timeline timeline, Appendable out) throws IOException {
        var names = new TextContext(recap.players().stream().collect(Collectors.toUnmodifiableMap(RecapPlayer::id, RecapPlayer::name)),
            recap.roles().stream().collect(Collectors.toUnmodifiableMap(RecapRole::id,
                role -> EnglishCatalog.plainText(net.methanium.veiled.presentation.recap.RecapPresentationRegistry.roleNameKey(role)))));
        out.append(message(recap.story().title(), names)).append('\n');
        for (var subtitle : recap.story().subtitles()) out.append(message(subtitle.message(), names)).append('\n');
        if (!recap.settings().isEmpty()) {
            out.append("\n## Match settings\n\n");
            for (var setting : new java.util.TreeMap<>(recap.settings()).entrySet()) {
                out.append(setting.getKey()).append(": ").append(setting.getValue()).append('\n');
            }
        }
        timeline.write(new RowConsumer<IOException>() {
            private RecapSectionId previous;

            @Override
            public void accept(RecapRow row) throws IOException {
                if (!row.section().equals(previous)) {
                    String key = "result.veiled.section." + row.section().kind().name().toLowerCase(Locale.ROOT);
                    out.append('\n').append(String.format(Locale.ROOT, EnglishCatalog.text(key), row.section().round())).append('\n');
                    previous = row.section();
                }
                out.append(message(row.sentence(), names)).append('\n');
                for (var detail : row.details()) out.append("  ").append(message(detail, names)).append('\n');
                if (row.ballot().isPresent()) {
                    for (var vote : row.ballot().orElseThrow().voters()) {
                        out.append("  ").append(message(net.methanium.veiled.presentation.recap.BallotMessages.voter(vote), names)).append('\n');
                    }
                }
            }
        });
    }

    private String message(RecapMessage message, TextContext names) {
        var result = new StringBuilder();
        for (var part : net.methanium.veiled.presentation.text.TranslationTemplate.parse(EnglishCatalog.text(message.key()), message.arguments().size())) {
            switch (part) {
                case net.methanium.veiled.presentation.text.TranslationTemplate.Literal literal -> result.append(net.methanium.veiled.presentation.text.VeiledMarkup.parse(literal.value()).plainText());
                case net.methanium.veiled.presentation.text.TranslationTemplate.Slot slot -> result.append(argument(message.arguments().get(slot.index()), names));
            }
        }
        return result.toString();
    }

    private Object argument(RecapMessage.Argument argument, TextContext names) {
        return switch (argument) {
            case RecapMessage.Player player -> markdownLiteral(names.players().getOrDefault(player.id(), player.id().toString()));
            case RecapMessage.Role role -> names.roles().getOrDefault(role.id(),
                EnglishCatalog.plainText(net.methanium.veiled.presentation.recap.RecapPresentationRegistry.roleNameKey(role.id())));
            case RecapMessage.Text text -> markdownLiteral(text.value());
            case RecapMessage.Number number -> number.value();
            case RecapMessage.TeamRef team -> EnglishCatalog.plainText("team.veiled." + team.value().name().toLowerCase(Locale.ROOT));
            case RecapMessage.ArchetypeRef archetype -> EnglishCatalog.plainText("archetype.veiled." + archetype.value().name().toLowerCase(Locale.ROOT));
            case RecapMessage.TermRef term -> EnglishCatalog.plainText(net.methanium.veiled.presentation.text.GameTerm.require(term.id()).nameTranslationKey());
            case RecapMessage.Nested nested -> message(nested.value(), names);
            case RecapMessage.Sequence sequence -> {
                var values = sequence.values().stream().map(value -> message(value, names)).toList();
                if (values.size() < 2) yield values.isEmpty() ? "" : values.getFirst();
                if (values.size() == 2) yield String.format(Locale.ROOT, EnglishCatalog.text("result.veiled.list.pair"), values.get(0), values.get(1));
                yield String.join(EnglishCatalog.text("result.veiled.list.separator"), values.subList(0, values.size() - 1))
                    + EnglishCatalog.text("result.veiled.list.final_separator") + values.getLast();
            }
        };
    }
    private String markdownLiteral(String value) {
        return value.replace("\\", "\\\\").replaceAll("([`*_{}\\[\\]()#+.!<>~|])", "\\\\$1");
    }
}
