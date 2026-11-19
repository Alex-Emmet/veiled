package net.methanium.veiled.presentation.text;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Tokenises trusted templates before substituting literal player-supplied values. */
public final class TranslationTemplate {
    public sealed interface Part permits Literal, Slot {}
    public record Literal(String value) implements Part {}
    public record Slot(int index) implements Part {}
    private TranslationTemplate() {}
    public static List<Part> parse(String template, int argumentCount) {
        Objects.requireNonNull(template);
        if (argumentCount < 0) throw new IllegalArgumentException("Negative argument count");
        var result = new ArrayList<Part>();
        var literal = new StringBuilder();
        int implicit = 0;
        for (int i = 0; i < template.length();) {
            char ch = template.charAt(i++);
            if (ch != '%') { literal.append(ch); continue; }
            if (i == template.length()) throw new IllegalArgumentException("Incomplete placeholder");
            if (template.charAt(i) == '%') { literal.append('%'); i++; continue; }
            int begin = i;
            while (i < template.length() && template.charAt(i) >= '0' && template.charAt(i) <= '9') i++;
            int slot;
            if (i > begin) {
                if (i == template.length() || template.charAt(i++) != '$') throw new IllegalArgumentException("Expected positional placeholder");
                try { slot = Math.subtractExact(Integer.parseInt(template.substring(begin, i - 1)), 1); }
                catch (ArithmeticException | NumberFormatException invalid) { throw new IllegalArgumentException("Invalid placeholder index", invalid); }
            } else slot = implicit++;
            if (i == template.length() || template.charAt(i++) != 's') throw new IllegalArgumentException("Unsupported placeholder format");
            if (slot < 0 || slot >= argumentCount) throw new IllegalArgumentException("Placeholder outside arguments");
            if (!literal.isEmpty()) { result.add(new Literal(literal.toString())); literal.setLength(0); }
            result.add(new Slot(slot));
        }
        if (!literal.isEmpty()) result.add(new Literal(literal.toString()));
        return List.copyOf(result);
    }
}
