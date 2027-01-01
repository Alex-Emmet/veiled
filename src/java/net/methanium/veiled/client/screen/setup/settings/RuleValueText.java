package net.methanium.veiled.client.screen.setup.settings;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.methanium.veiled.config.model.VeiledTicks;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.config.settings.GameSettingDefinition;
import net.methanium.veiled.config.settings.GameSettingType;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

/** Short names, readable values and step sizes for the lobby's rule pages. */
public final class RuleValueText {
    private static final Set<String> TIMES = Set.of("maxNominationsByPlayer", "maxNominationsOfPlayer", "maxEarlyEndCallsByPlayer");

    private RuleValueText() {}

    public static Component name(String id) {
        String key = "lobby.veiled.rule." + GameSettingText.snakeCase(id);
        return Component.translatable(Language.getInstance().has(key) ? key : GameSettingText.labelKey(GameSettingCatalog.require(id)));
    }
    public static Component help(String id) {
        String key = GameSettingText.labelKey(GameSettingCatalog.require(id));
        return Component.translatable(Language.getInstance().has(key + ".tooltip") ? key + ".tooltip" : key);
    }

    public static Component value(String id, String input) {
        var definition = GameSettingCatalog.require(id);
        if (!GameSettingWidgetFactory.validInput(definition, input)) return Component.literal(input);
        Object value = definition.parse(input);
        if (definition.isAutomaticValue(value)) return Component.translatable("lobby.veiled.rule.automatic");
        return switch (definition.type()) {
            case TICKS -> Component.literal(duration((Long) value));
            case BOOLEAN -> Component.translatable((Boolean) value ? "options.on" : "options.off");
            case CHOICE -> {
                String key = "lobby.veiled.rule." + GameSettingText.snakeCase(id) + "." + input.toLowerCase(Locale.ROOT);
                yield Language.getInstance().has(key) ? Component.translatable(key) : GameSettingText.choice(definition, input);
            }
            case INTEGER -> Component.literal(value + (TIMES.contains(id) ? "x" : ""));
            case DECIMAL -> Component.literal(definition.inputValue(value));
        };
    }

    public static boolean same(String id, String first, String second) {
        var definition = GameSettingCatalog.require(id);
        return first.equals(second) || GameSettingWidgetFactory.validInput(definition, first)
            && GameSettingWidgetFactory.validInput(definition, second) && definition.parse(first).equals(definition.parse(second));
    }

    private static String duration(long ticks) {
        long seconds = ticks / VeiledTicks.SECOND;
        if (ticks % VeiledTicks.SECOND != 0) return String.format(Locale.ROOT, "%.2f", (double) ticks / VeiledTicks.SECOND).replaceFirst("0$", "") + "s";
        if (seconds < 60) return seconds + "s";
        return seconds / 60 + "m" + (seconds % 60 == 0 ? "" : seconds % 60 + "s");
    }

    /** A plain number typed for a duration means seconds, as the page shows it. */
    public static String typed(String id, String text) {
        String value = text.strip();
        if (GameSettingCatalog.require(id).type() == GameSettingType.TICKS && value.matches("\\d+")) return value + "s";
        return TIMES.contains(id) && value.matches("\\d+x") ? value.substring(0, value.length() - 1) : value;
    }

    public static boolean typeable(String id) {
        var type = GameSettingCatalog.require(id).type();
        return type != GameSettingType.BOOLEAN && type != GameSettingType.CHOICE;
    }

    public static String step(String id, String input, boolean up) {
        var definition = GameSettingCatalog.require(id);
        if (!GameSettingWidgetFactory.validInput(definition, input)) return input;
        return switch (definition.type()) {
            case TICKS -> definition.inputValue(stepTicks((Long) definition.parse(input), up));
            case INTEGER -> Integer.toString(Math.max(0, (Integer) definition.parse(input) + (up ? 1 : -1)));
            case DECIMAL -> {
                double step = 0.05, value = (Double) definition.parse(input);
                yield definition.inputValue(Math.max(0, Math.round((value + (up ? step : -step)) * 100) / 100.0));
            }
            case BOOLEAN -> Boolean.toString(!(Boolean) definition.parse(input));
            case CHOICE -> cycle(definition, input, up);
        };
    }

    private static long stepTicks(long ticks, boolean up) {
        long seconds = (up ? ticks : ticks - 1) / VeiledTicks.SECOND;
        long step = seconds < 1 ? 5 : VeiledTicks.seconds(seconds < 10 ? 1 : seconds < 60 ? 5 : seconds < 300 ? 15 : 60);
        return Math.max(0, up ? (Math.floorDiv(ticks, step) + 1) * step : (Math.ceilDiv(ticks, step) - 1) * step);
    }

    private static String cycle(GameSettingDefinition definition, String input, boolean up) {
        List<String> choices = definition.allowedValues();
        int index = choices.indexOf(input.toUpperCase(Locale.ROOT));
        return choices.get(Math.floorMod(index + (up ? 1 : -1), choices.size()));
    }
}
