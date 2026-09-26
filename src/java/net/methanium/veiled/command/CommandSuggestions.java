package net.methanium.veiled.command;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;

final class CommandSuggestions {
    private CommandSuggestions() {}

    static boolean matches(SuggestionsBuilder builder, String candidate) {
        return candidate.toLowerCase(Locale.ROOT)
            .startsWith(builder.getRemaining().toLowerCase(Locale.ROOT));
    }

    static CompletableFuture<Suggestions> suggest(
            SuggestionsBuilder builder,
            Stream<String> values) {
        values.distinct().sorted().filter(value -> matches(builder, value))
            .forEach(builder::suggest);
        return builder.buildFuture();
    }
}
