package quality;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

final class JsonOutput {
    private JsonOutput() {}
    static void write(Path path, Object value) throws IOException {
        Files.writeString(path, encode(value) + "\n", StandardCharsets.UTF_8);
    }
    static String encode(Object value) {
        if (value == null) return "null";
        if (value instanceof String text) return quoted(text);
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof Map<?, ?> map) {
            return "{" + String.join(",", map.entrySet().stream()
                .sorted(java.util.Comparator.comparing(e -> e.getKey().toString()))
                .map(e -> quoted(e.getKey().toString()) + ":" + encode(e.getValue())).toList()) + "}";
        }
        if (value instanceof Iterable<?> values) {
            var parts = new java.util.ArrayList<String>();
            for (Object element : values) parts.add(encode(element));
            return "[" + String.join(",", parts) + "]";
        }
        throw new IllegalArgumentException("Unsupported JSON value: " + value.getClass());
    }
    private static String quoted(String text) {
        StringBuilder result = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            switch (ch) {
                case '"' -> result.append("\\\"");
                case '\\' -> result.append("\\\\");
                case '\n' -> result.append("\\n");
                case '\r' -> result.append("\\r");
                case '\t' -> result.append("\\t");
                default -> {
                    if (ch < 32) result.append(String.format("\\u%04x", (int) ch));
                    else result.append(ch);
                }
            }
        }
        return result.append('"').toString();
    }
}
