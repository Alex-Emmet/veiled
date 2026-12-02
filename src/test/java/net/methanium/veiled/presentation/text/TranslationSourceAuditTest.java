package net.methanium.veiled.presentation.text;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;

final class TranslationSourceAuditTest {
    @Test
    void distinguishesLiteralDynamicAndCommentedUses() throws Exception {
        var file = new SimpleJavaFileObject(URI.create("string:///Probe.java"), javax.tools.JavaFileObject.Kind.SOURCE) {
            @Override public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return """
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
                    """;
            }
        };
        var result = TranslationSourceAudit.parse(ToolProvider.getSystemJavaCompiler(), List.of(file));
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
    void comparesSlotsWithoutTreatingLiteralPercentsAsArguments() {
        assertEquals(Set.of(0, 1), TranslationSourceAudit.argumentSlots("%2$s %1$s %2$s %% %s"));
        assertEquals(Set.of(), TranslationSourceAudit.argumentSlots("50%"));
    }
}
