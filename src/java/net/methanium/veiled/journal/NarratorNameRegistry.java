package net.methanium.veiled.journal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import net.methanium.veiled.game.GameSession;

public final class NarratorNameRegistry {
    private static final List<String> FALLBACK_NAMES = List.of(
        "Alice", "Bob", "Charlie", "Diana", "Eve", "Frank", "Grace", "Henry",
        "Iris", "Jack", "Karen", "Leo", "Maya", "Noah", "Olivia", "Peter"
    );
    private static final Pattern NUMBERED_GENERIC = Pattern.compile("(?i)^(?:veiled)?(?:dev|test|player|user)[_-]?\\d+$");

    private final Map<UUID, NarratorName> names;

    private NarratorNameRegistry(Map<UUID, NarratorName> names) {
        this.names = Collections.unmodifiableMap(new LinkedHashMap<>(names));
    }

    public static NarratorNameRegistry create(GameSession session) {
        Map<UUID, String> originals = new LinkedHashMap<>();
        for (var player : session.playersBySeat()) originals.put(player.id(), session.playerName(player.id()));

        Map<UUID, String> proposed = new LinkedHashMap<>();
        for (var entry : originals.entrySet()) proposed.put(entry.getKey(), simplify(entry.getValue()));

        Map<String, Long> counts = proposed.values().stream().collect(java.util.stream.Collectors.groupingBy(
            value -> value.toLowerCase(Locale.ROOT), LinkedHashMap::new, java.util.stream.Collectors.counting()));
        Set<String> reserved = new HashSet<>();
        for (String value : proposed.values()) {
            String key = key(value);
            if (!value.isBlank() && !looksGeneric(value) && counts.get(key) == 1) reserved.add(key);
        }

        Map<UUID, NarratorName> result = new LinkedHashMap<>();
        Set<String> used = new HashSet<>();
        int fallbackIndex = 0;
        for (var entry : originals.entrySet()) {
            UUID id = entry.getKey();
            String original = entry.getValue();
            String candidate = proposed.get(id);
            if (candidate.isBlank() || looksGeneric(candidate) || counts.get(key(candidate)) > 1) {
                while (fallbackIndex < FALLBACK_NAMES.size()
                    && (used.contains(key(FALLBACK_NAMES.get(fallbackIndex)))
                        || reserved.contains(key(FALLBACK_NAMES.get(fallbackIndex))))) fallbackIndex++;
                candidate = fallbackIndex < FALLBACK_NAMES.size()
                    ? FALLBACK_NAMES.get(fallbackIndex++) : "Player " + (result.size() + 1);
            }
            used.add(key(candidate));
            result.put(id, new NarratorName(id, original, candidate));
        }
        return new NarratorNameRegistry(result);
    }

    public String display(UUID player) {
        NarratorName name = names.get(player);
        return name == null ? player.toString() : name.display();
    }

    public String original(UUID player) {
        NarratorName name = names.get(player);
        return name == null ? player.toString() : name.original();
    }

    public List<NarratorName> all() { return List.copyOf(names.values()); }

    static String simplify(String original) {
        String name = original.trim()
            .replaceFirst("(?i)^x{1,2}[_\\-.]*", "")
            .replaceFirst("(?i)[_\\-.]*x{1,2}$", "")
            .replaceAll("^[*\\-.]+|[*\\-.]+$", "");
        name = normalizeEmbeddedLeet(name);
        var suffix = Pattern.compile("^(.+?)[_-]?(\\d+)$").matcher(name);
        if (suffix.matches()) {
            String base = suffix.group(1);
            long letters = base.chars().filter(Character::isLetter).count();
            boolean otherDigits = base.chars().anyMatch(Character::isDigit);
            if (letters >= 3 && !otherDigits) name = base;
        }
        name = name.replaceAll("[_-]+", " ").replaceAll("\\s+", " ").trim();
        List<String> words = new ArrayList<>();
        for (String word : name.split(" ")) {
            if (word.isEmpty()) continue;
            boolean uniform = word.equals(word.toLowerCase(Locale.ROOT)) || word.equals(word.toUpperCase(Locale.ROOT));
            words.add(uniform ? Character.toUpperCase(word.charAt(0)) + word.substring(1).toLowerCase(Locale.ROOT) : word);
        }
        return String.join(" ", words);
    }

    private static String normalizeEmbeddedLeet(String input) {
        StringBuilder output = new StringBuilder();
        for (int index = 0; index < input.length(); index++) {
            char current = input.charAt(index);
            boolean betweenLetters = index > 0 && index + 1 < input.length()
                && Character.isLetter(input.charAt(index - 1)) && Character.isLetter(input.charAt(index + 1));
            if (Character.isDigit(current) && betweenLetters) {
                output.append(switch (current) {
                    case '0' -> 'o'; case '1' -> 'i'; case '3' -> 'e';
                    case '4' -> 'a'; case '5' -> 's'; case '7' -> 't'; default -> current;
                });
            } else output.append(current);
        }
        return output.toString();
    }

    private static boolean looksGeneric(String value) {
        String normalized = value.toLowerCase(Locale.ROOT).replace(" ", "");
        return normalized.equals("player") || normalized.equals("user") || normalized.equals("test")
            || normalized.equals("dev") || normalized.equals("veileddev") || NUMBERED_GENERIC.matcher(normalized).matches();
    }

    private static String key(String value) { return value.toLowerCase(Locale.ROOT); }
}
