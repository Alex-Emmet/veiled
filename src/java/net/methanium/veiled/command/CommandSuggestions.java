package net.methanium.veiled.command;

import java.util.Locale;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;

final class CommandSuggestions {
    private CommandSuggestions() {}

    static boolean matches(SuggestionsBuilder builder, String candidate) {
        return matches(builder.getRemaining(), candidate);
    }

    static boolean matches(String remaining, String candidate) {
        return candidate.toLowerCase(Locale.ROOT).startsWith(remaining.toLowerCase(Locale.ROOT));
    }

    static CompletableFuture<Suggestions> suggest(
            SuggestionsBuilder builder,
            Stream<String> values) {
        values.distinct().sorted().filter(value -> matches(builder, value))
            .forEach(builder::suggest);
        return builder.buildFuture();
    }

    static java.util.List<String> idsNotIn(Collection<String> candidates, Collection<String> excluded) {
        Set<String> excludedIds = Set.copyOf(excluded);
        return candidates.stream().filter(id -> !excludedIds.contains(id)).distinct().sorted().toList();
    }
}
