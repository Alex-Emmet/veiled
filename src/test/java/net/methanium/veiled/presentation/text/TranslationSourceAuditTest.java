package net.methanium.veiled.presentation.text;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import net.methanium.veiled.game.mechanics.meeting.nomination.NominationPolicy.Rejection;
import net.methanium.veiled.game.session.error.GameRuleException;
import org.junit.jupiter.api.Test;

final class TranslationSourceAuditTest {
    @Test
    void distinguishesLiteralDynamicAndCommentedUses() throws Exception {
        var result = parseProbe("""
            import net.minecraft.network.chat.Component;
            import static net.minecraft.network.chat.Component.translatable;
            class Probe {
                void run(String key) {
                    // Component.translatable("screen.veiled.comment");
                    Component.translatable("screen.veiled.missing");
                    Component.translatable(("screen." + "veiled.known"), "value");
                    Component.translatable("screen.veiled.esc\\141ped");
                    translatable(key);
                    Component.translatableWithFallback("screen.veiled.fallback", "fallback");
                    net.methanium.veiled.client.screen.book.reference.RoleBookText.translated("screen.veiled.book");
                    Other.translatable("screen.veiled.unrelated");
                }
            }
            """);
        assertEquals(List.of("screen.veiled.missing", "screen.veiled.known", "screen.veiled.escaped",
            "screen.veiled.fallback", "screen.veiled.book"), result.literal().stream().map(TranslationSourceAudit.Use::key).toList());
        assertEquals(1, result.dynamic().size());
        var violations = TranslationSourceAudit.violations(result, Map.of(
            "screen.veiled.known", "%s", "screen.veiled.escaped", "Escaped", "screen.veiled.fallback", "%1$s",
            "screen.veiled.book", "Book"));
        assertEquals(2, violations.size());
        assertTrue(violations.getFirst().contains("Probe.java:6 missing screen.veiled.missing"));
        assertTrue(violations.getLast().contains("supplies too few arguments"));
    }

    @Test
    void auditsLiteralAndGeneratedRuleCodesAtTheirProducers() throws Exception {
        String source = """
            package net.methanium.veiled.game.session.error;
            import java.util.List;
            import static net.methanium.veiled.game.session.error.RuleErrorCode.UNKNOWN_PLAYER;
            import static net.methanium.veiled.network.VeiledNetworking.sendFailure;
            class Probe {
                void run(boolean waiting, Rejection rejection, Throwable failure) {
                    new GameRuleException("RESOLUTION_PENDING");
                    new GameRuleException(("GAME." + "EXECUTION_CANNOT_BE_SKIPPED"));
                    new GameRuleException(waiting ? "MATCH_STARTING" : "MATCH_PAUSED");
                    new GameRuleException("UNKNOWN_PLAYER", List.of("Alice"));
                    new GameRuleException("UNKNOWN_PLAYER");
                    new GameRuleException("INVALID_UNREGISTERED_CODE");
                    new GameRuleException(blockedBeforeTarget());
                    new GameRuleException("NOMINATION_" + rejection.name());
                    sendFailure(null, "start", "MATCH_FAULTED");
                    sendFailure(null, "start", "INVALID_WRAPPER_CODE");
                    sendFailure(null, "start", failure);
                    sendFailure(null, "start", UNKNOWN_PLAYER);
                    GameRuleException.of(RuleErrorCode.UNKNOWN_PLAYER);
                    GameRuleException.of(RuleErrorCode.RESOLUTION_PENDING);
                    GameRuleException.of(blockedBeforeTargetCode());
                    GameRuleException.of(rejection.ruleCode());
                }
            }
            """;

        var result = parseProbe(source);
        assertEquals(List.of("error.veiled.resolution_pending", "error.veiled.game.execution_cannot_be_skipped",
            "error.veiled.match_starting", "error.veiled.match_paused", "error.veiled.unknown_player",
            "error.veiled.unknown_player", "error.veiled.match_faulted", "error.veiled.unknown_player",
            "error.veiled.unknown_player", "error.veiled.resolution_pending"),
            result.literal().stream().map(TranslationSourceAudit.Use::key).toList());
        var violations = TranslationSourceAudit.violations(result, Map.of(
            "error.veiled.resolution_pending", "Wait", "error.veiled.game.execution_cannot_be_skipped", "Continue",
            "error.veiled.match_starting", "Starting", "error.veiled.match_paused", "Paused",
            "error.veiled.unknown_player", "%s is unknown", "error.veiled.match_faulted", "Faulted"));
        assertEquals(7, violations.size());
        for (String expected : List.of("INVALID_UNREGISTERED_CODE", "blockedBeforeTarget()",
                "rejection.name()", "INVALID_WRAPPER_CODE")) {
            assertTrue(violations.stream().anyMatch(violation -> violation.contains(expected)), expected);
        }
        assertEquals(3, violations.stream()
            .filter(violation -> violation.contains("supplies too few arguments for error.veiled.unknown_player")).count());
    }

    @Test
    void nominationRejectsWithTheExistingCodes() {
        for (var rejection : Rejection.values()) {
            assertEquals("NOMINATION_" + rejection.name(), GameRuleException.of(rejection.ruleCode()).code());
        }
    }

    @Test
    void comparesSlotsWithoutTreatingLiteralPercentsAsArguments() {
        assertEquals(Set.of(0, 1), TranslationSourceAudit.argumentSlots("%2$s %1$s %2$s %% %s"));
        assertEquals(Set.of(), TranslationSourceAudit.argumentSlots("50%"));
    }

    private static TranslationSourceAudit.Audit parseProbe(String source) throws Exception {
        var file = new SimpleJavaFileObject(URI.create("string:///Probe.java"), javax.tools.JavaFileObject.Kind.SOURCE) {
            @Override public CharSequence getCharContent(boolean ignoreEncodingErrors) { return source; }
        };
        return TranslationSourceAudit.parse(ToolProvider.getSystemJavaCompiler(), List.of(file));
    }
}
