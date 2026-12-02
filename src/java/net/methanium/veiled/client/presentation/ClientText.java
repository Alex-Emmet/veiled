package net.methanium.veiled.client.presentation;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.*;

import java.util.Locale;
import java.util.UUID;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

public final class ClientText {
    private ClientText() {}

    public static Component phase(MatchPhase phase) {
        String key = switch (phase) {
            case STARTING -> "phase.veiled.starting";
            case MORNING -> "phase.veiled.morning";
            case FREE_DAY -> "phase.veiled.free_day";
            case MEETING -> "phase.veiled.meeting";
            case RETURN_HOME -> "phase.veiled.return_home";
            case NIGHT_SELECTION, NIGHT_RESOLUTION -> "phase.veiled.night";
            case GAME_END -> "phase.veiled.game_end";
        };
        return Component.translatable(key);
    }

    public static Component role(String id) {
        return Component.translatable("role.veiled." + id + ".name");
    }

    public static Component ability(String id) {
        return Component.translatable("ability.veiled." + id + ".name");
    }

    public static Component abilityDescription(String id) {
        return Component.translatable("ability.veiled." + id + ".description");
    }

    public static Component team(String name) {
        return Component.translatable("team.veiled." + name.toLowerCase(Locale.ROOT));
    }

    public static Component archetype(String name) {
        return Component.translatable("archetype.veiled." + name.toLowerCase(Locale.ROOT));
    }

    public static MutableComponent count(long count, String keyRoot) {
        String suffix = count == 1 ? ".one" : ".many";
        return Component.translatable(keyRoot + suffix, count);
    }

    public static String playerName(PlayerGameView view, UUID id) {
        if (id == null) return "-";
        return view.players().stream().filter(player -> player.id().equals(id)).map(player -> player.name())
            .findFirst().orElse(id.toString());
    }
}
