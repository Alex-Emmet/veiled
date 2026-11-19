package net.methanium.veiled.config.settings;

import net.methanium.veiled.config.model.VeiledTicks;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SettingParser {
    private static final Pattern PART = Pattern.compile("(\\d+)(t|s|m)");
    private SettingParser() {}

    public static long ticks(String input) {
        if (input.matches("\\d+")) return Long.parseLong(input);
        Matcher matcher = PART.matcher(input);
        long total = 0;
        int end = 0;
        while (matcher.find()) {
            if (matcher.start() != end) throw invalid(input);
            long value = Long.parseLong(matcher.group(1));
            long multiplier = switch (matcher.group(2)) {
                case "t" -> 1;
                case "s" -> VeiledTicks.SECOND;
                case "m" -> VeiledTicks.seconds(60);
                default -> throw invalid(input);
            };
            total = Math.addExact(total, Math.multiplyExact(value, multiplier));
            end = matcher.end();
        }
        if (end != input.length() || end == 0) throw invalid(input);
        return total;
    }

    private static IllegalArgumentException invalid(String input) {
        return new IllegalArgumentException("Invalid duration: " + input);
    }
}
