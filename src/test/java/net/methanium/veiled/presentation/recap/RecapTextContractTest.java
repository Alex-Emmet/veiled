package net.methanium.veiled.presentation.recap;

import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;

import java.util.*;
import net.methanium.veiled.presentation.recap.model.*;
import net.methanium.veiled.game.mechanics.meeting.*;
import net.methanium.veiled.presentation.text.TranslationTemplate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecapTextContractTest {
    @Test void titleFormsComposeGrammaticalEnglishAndGermanSentences() throws Exception {
        var saint = RecapMessage.of("result.veiled.ending.saint_executed.title");
        var history = new RecapMessage.Sequence(List.of(RecapMessage.of("result.veiled.modifier.scarlet_succession.chain_after")));
        var endings = new RecapMessage.Sequence(List.of(
            RecapMessage.of("result.veiled.ending.saint_executed.chain_subject"),
            RecapMessage.of("result.veiled.ending.heretic_execution.chain_subject")));
        var titles = List.of(saint,
            RecapMessage.of("result.veiled.chain.sequence", history,
                new RecapMessage.Nested(RecapMessage.of("result.veiled.ending.martyr_executed.chain_subject"))),
            RecapMessage.of("result.veiled.chain.sequence_joint", history,
                new RecapMessage.Nested(RecapMessage.of("result.veiled.value.list", endings))),
            RecapMessage.of("result.veiled.chain.before_interaction",
                new RecapMessage.Sequence(List.of(RecapMessage.of("result.veiled.modifier.snake_charm.chain_after"))),
                new RecapMessage.Nested(RecapMessage.of("result.veiled.interaction.heretic_saint.clause"))));
        var expected = Map.of("en_us", List.of("The Saint's Fall",
            "After Scarlet Succession came the Martyr's Triumph.",
            "After Scarlet Succession came the Saint's Fall and the Heretic's Prophecy.",
            "After the Stolen Crown, the Saint's Fall fulfilled the Heretic's Prophecy."),
            "de_de", List.of("Der Fall des Heiligen",
            "Nach der scharlachroten Nachfolge kam der Triumph des Märtyrers.",
            "Nach der scharlachroten Nachfolge kamen der Fall des Heiligen und die Prophezeiung des Ketzers.",
            "Nach der gestohlenen Krone fiel die Entscheidung. Der Fall des Heiligen erfüllte die Prophezeiung des Ketzers."));
        for (var locale : expected.entrySet()) {
            try (var input = getClass().getResourceAsStream("/assets/veiled/lang/" + locale.getKey() + ".json")) {
                assertNotNull(input);
                var json = com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(input, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                var catalog = json.entrySet().stream().collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().getAsString()));
                assertEquals(locale.getValue(), titles.stream().map(title -> titleText(title, catalog)).toList());
            }
        }
    }

    private static String titleText(RecapMessage message, Map<String, String> catalog) {
        var result = new StringBuilder();
        for (var part : TranslationTemplate.parse(catalog.get(message.key()), message.arguments().size())) {
            if (part instanceof TranslationTemplate.Literal literal) result.append(literal.value());
            else {
                var argument = message.arguments().get(((TranslationTemplate.Slot) part).index());
                if (argument instanceof RecapMessage.Nested nested) result.append(titleText(nested.value(), catalog));
                else if (argument instanceof RecapMessage.Sequence sequence) {
                    var values = sequence.values().stream().map(value -> titleText(value, catalog)).toList();
                    if (values.size() == 2) result.append(String.format(Locale.ROOT, catalog.get("result.veiled.list.pair"), values.getFirst(), values.getLast()));
                    else result.append(String.join(catalog.get("result.veiled.list.separator"), values));
                } else throw new AssertionError("Unexpected title argument");
            }
        }
        return result.toString();
    }

    @Test void substitutionDoesNotParsePlayerTextAsMarkup() {
        assertEquals(List.of(new TranslationTemplate.Literal("A % "), new TranslationTemplate.Slot(1),
            new TranslationTemplate.Literal(" / "), new TranslationTemplate.Slot(0)), TranslationTemplate.parse("A %% %2$s / %s", 2));
        for (String broken : List.of("%", "%d", "%0$s", "%3$s", "%999999999999999999$s"))
            assertThrows(IllegalArgumentException.class, () -> TranslationTemplate.parse(broken, 2));
    }
    @Test void ballotStatusesHaveOneSharedProjection() {
        var player = UUID.randomUUID();
        assertEquals("result.veiled.ballot.vote.ineligible", BallotMessages.voter(new BallotVoterView(player, BallotEntryStatus.INELIGIBLE, VoteIntent.NO, EffectiveVoteState.NO, List.of())).key());
        assertEquals("result.veiled.ballot.vote.not_reached", BallotMessages.voter(new BallotVoterView(player, BallotEntryStatus.NOT_REACHED, null, null, List.of())).key());
        assertEquals("result.veiled.ballot.vote.pending", BallotMessages.voter(new BallotVoterView(player, BallotEntryStatus.PENDING_AT_CLOSE, VoteIntent.YES, EffectiveVoteState.PENDING, List.of())).key());
        var spentLastToken = new BallotVoterView(player, BallotEntryStatus.LOCKED, VoteIntent.YES, EffectiveVoteState.YES, List.of());
        assertEquals("result.veiled.ballot.vote", BallotMessages.voter(spentLastToken).key());
        var modified = BallotMessages.voter(new BallotVoterView(player, BallotEntryStatus.LOCKED, VoteIntent.YES, EffectiveVoteState.NO,
            List.of(RecapMessage.of("result.veiled.ballot.reason.no_ghost_vote"))));
        RecapPresentationRegistry.validate(modified);
        assertEquals("result.veiled.ballot.vote.modified", modified.key());
    }
}
