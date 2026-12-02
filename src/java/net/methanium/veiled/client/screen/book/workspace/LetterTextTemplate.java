package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.book.reference.RoleBookTermStyle;
import net.methanium.veiled.client.screen.letters.model.LetterParagraph;
import net.methanium.veiled.client.screen.letters.model.LetterSpan;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import net.methanium.veiled.presentation.text.GameTerm;

import net.minecraft.network.chat.Component;

final class LetterTextTemplate {
    private static final Pattern TOKEN = Pattern.compile("\\[\\[(arg|term):([^]|]+)(?:\\|([^]]+))?]]");
    private LetterTextTemplate() {}

    static LetterParagraph translated(String key, Map<String, LetterSpan> args) {
        return parse(Component.translatable(key).getString(), args);
    }

    static LetterParagraph translatedList(String key, List<LetterSpan> values, String joinKey) {
        return translatedList(key, values, joinKey, Map.of());
    }

    static LetterParagraph translatedList(String key, List<LetterSpan> values, String joinKey, Map<String, LetterSpan> arguments) {
        Map<String, LetterSpan> args = new HashMap<>(arguments);
        var tokens = new StringBuilder();
        for (int index = 0; index < values.size(); index++) {
            String argument = "item_" + index;
            args.put(argument, values.get(index));
            if (index > 0) {
                String separator = index + 1 < values.size() ? "middle" : values.size() == 2 ? "pair" : "last";
                tokens.append(Component.translatable(joinKey + "." + separator).getString());
            }
            tokens.append("[[arg:").append(argument).append("]]");
        }
        return parse(Component.translatable(key, tokens.toString()).getString(), args);
    }

    static LetterParagraph parse(String template, Map<String, LetterSpan> args) {
        var spans = new ArrayList<LetterSpan>();
        var matcher = TOKEN.matcher(template);
        int end = 0;
        while (matcher.find()) {
            if (matcher.start() > end) spans.add(LetterSpan.text(Component.literal(template.substring(end, matcher.start()))));
            if (matcher.group(1).equals("arg")) {
                var argument = args.get(matcher.group(2));
                if (argument == null) throw new IllegalArgumentException("Missing letter argument: " + matcher.group(2));
                spans.add(argument);
            } else {
                if (matcher.group(3) == null) throw new IllegalArgumentException("Letter term has no visible text");
                spans.add(LetterSpan.text(RoleBookTermStyle.style(GameTerm.require(matcher.group(2)), Component.literal(matcher.group(3)))));
            }
            end = matcher.end();
        }
        if (end < template.length()) spans.add(LetterSpan.text(Component.literal(template.substring(end))));
        return new LetterParagraph(spans);
    }
}
