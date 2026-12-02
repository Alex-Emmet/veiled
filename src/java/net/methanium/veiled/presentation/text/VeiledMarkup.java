package net.methanium.veiled.presentation.text;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

public final class VeiledMarkup {
    private static final Pattern TOKEN = Pattern.compile("\\[\\[(term|chance|role):([a-z0-9_]+)\\|([^\\]]+)]]");

    private VeiledMarkup() {}

    public static Parsed parse(String input) {
        var tokens = new ArrayList<Token>();
        var matcher = TOKEN.matcher(input);
        int cursor = 0;
        while (matcher.find()) {
            if (matcher.start() > cursor) tokens.add(Token.text(input.substring(cursor, matcher.start())));
            TokenKind kind = switch (matcher.group(1)) {
                case "term" -> TokenKind.TERM;
                case "chance" -> TokenKind.CHANCE;
                case "role" -> TokenKind.ROLE;
                default -> throw new IllegalStateException();
            };
            String id = matcher.group(2);
            if (kind == TokenKind.TERM) GameTerm.require(id);
            tokens.add(new Token(kind, id, matcher.group(3)));
            cursor = matcher.end();
        }
        if (cursor < input.length()) tokens.add(Token.text(input.substring(cursor)));
        return new Parsed(tokens);
    }

    public enum TokenKind { TEXT, TERM, CHANCE, ROLE }

    public record Token(TokenKind kind, String id, String visible) {
        static Token text(String value) { return new Token(TokenKind.TEXT, null, value); }
    }

    public record Parsed(List<Token> tokens) {
        public Parsed { tokens = List.copyOf(tokens); }

        public String plainText() {
            StringBuilder result = new StringBuilder();
            for (Token token : tokens) result.append(token.visible());
            return result.toString();
        }

        public Set<GameTerm> terms() {
            Set<GameTerm> result = new LinkedHashSet<>();
            for (Token token : tokens) {
                if (token.kind() == TokenKind.TERM) result.add(GameTerm.require(token.id()));
            }
            return Set.copyOf(result);
        }
    }
}
