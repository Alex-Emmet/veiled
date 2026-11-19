package quality;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Snapshot-compatible lexical metrics; no identifier or literal normalization. */
public final class JavaLines {
    public record Line(int physical, int id) {}
    public record Result(int physicalLines, int codeLines, List<Line> retained) {}
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_$\\u0080-\\uFFFF][A-Za-z0-9_$\\u0080-\\uFFFF]*");
    private static final Pattern NUMBER = Pattern.compile(
        "(?:0[xX][0-9a-fA-F_]+(?:\\.[0-9a-fA-F_]*)?(?:[pP][+-]?[0-9_]+)?[fFdDlL]?"
        + "|0[bB][01_]+[lL]?|(?:[0-9][0-9_]*(?:\\.[0-9_]*)?|\\.[0-9][0-9_]*)"
        + "(?:[eE][+-]?[0-9_]+)?[fFdDlL]?)");
    private static final Pattern OPERATOR = Pattern.compile(
        ">>>=|>>=|<<=|>>>|>>|<<|\\.\\.\\.|::|->|==|!=|<=|>=|&&|\\|\\||\\+\\+|--|"
        + "\\+=|-=|\\*=|/=|%=|&=|\\|=|\\^=|.");
    private final Map<List<String>, Integer> ids = new HashMap<>();
    private final List<List<String>> values = new ArrayList<>();

    public JavaLines() { values.add(List.of()); }
    public List<String> tokens(int id) { return values.get(id); }

    public Result read(String text) {
        String input = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] rawLines = input.split("\n", -1);
        int physical = input.isEmpty() ? 0 : rawLines.length - (input.endsWith("\n") ? 1 : 0);
        List<List<String>> tokens = new ArrayList<>();
        for (int i = 0; i < rawLines.length; i++) tokens.add(new ArrayList<>());
        boolean[] code = new boolean[rawLines.length];
        int at = 0, line = 0;
        boolean header = false;
        while (at < input.length()) {
            char ch = input.charAt(at);
            if (Character.isWhitespace(ch)) {
                if (ch == '\n') line++;
                at++;
                continue;
            }
            int end;
            boolean comment = false;
            if (input.startsWith("//", at)) {
                end = input.indexOf('\n', at + 2);
                if (end < 0) end = input.length();
                comment = true;
            } else if (input.startsWith("/*", at)) {
                end = input.indexOf("*/", at + 2);
                if (end < 0) throw new IllegalArgumentException("Unclosed block comment");
                end += 2;
                comment = true;
            } else if (input.startsWith("\"\"\"", at)) {
                end = textBlockEnd(input, at);
            } else if (ch == '"' || ch == '\'') {
                end = quotedEnd(input, at, ch);
            } else {
                end = match(IDENTIFIER, input, at);
                if (end < 0) end = match(NUMBER, input, at);
                if (end < 0) end = match(OPERATOR, input, at);
                if (end < 0) throw new IllegalArgumentException("Unlexed character at " + at);
            }
            String raw = input.substring(at, end);
            int beginLine = line;
            for (int i = at; i < end; i++) {
                char current = input.charAt(i);
                if (current == '\n') line++;
                else if (!comment && !Character.isWhitespace(current)) code[line] = true;
            }
            if (!comment) {
                if (raw.equals("package") || raw.equals("import")) header = true;
                if (!header) {
                    String[] parts = raw.split("\n", -1);
                    if (parts.length == 1) tokens.get(beginLine).add(raw);
                    else for (int i = 0; i < parts.length; i++) {
                        if (!parts[i].isBlank()) tokens.get(beginLine + i).add("TEXT_BLOCK_FRAGMENT:" + parts[i]);
                    }
                }
                if (header && raw.equals(";")) header = false;
            }
            at = end;
        }
        int codeLines = 0;
        List<Line> retained = new ArrayList<>();
        for (int i = 0; i < physical; i++) {
            if (code[i] && !rawLines[i].isBlank()) codeLines++;
            List<String> row = tokens.get(i);
            if (row.stream().allMatch(JavaLines::delimiter)) continue;
            List<String> canonical = row.stream().filter(t -> !t.equals("{") && !t.equals("}")).toList();
            Integer id = ids.get(canonical);
            if (id == null) {
                id = values.size();
                ids.put(canonical, id);
                values.add(canonical);
            }
            retained.add(new Line(i + 1, id));
        }
        return new Result(physical, codeLines, List.copyOf(retained));
    }

    private static boolean delimiter(String token) {
        return token.length() == 1 && "{}()[];,".contains(token);
    }
    private static int match(Pattern pattern, String input, int at) {
        var matcher = pattern.matcher(input).region(at, input.length());
        return matcher.lookingAt() ? matcher.end() : -1;
    }
    private static int quotedEnd(String input, int start, char quote) {
        for (int at = start + 1; at < input.length(); at++) {
            if (input.charAt(at) == '\\') at++;
            else if (input.charAt(at) == quote) return at + 1;
        }
        throw new IllegalArgumentException("Unclosed quoted token");
    }
    private static int textBlockEnd(String input, int start) {
        for (int at = start + 3; ; at++) {
            at = input.indexOf("\"\"\"", at);
            if (at < 0) throw new IllegalArgumentException("Unclosed text block");
            int backslashes = 0;
            for (int i = at - 1; i >= 0 && input.charAt(i) == '\\'; i--) backslashes++;
            if (backslashes % 2 == 0) return at + 3;
        }
    }
}
