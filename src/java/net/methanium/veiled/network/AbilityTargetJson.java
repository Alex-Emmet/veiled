package net.methanium.veiled.network;

import com.google.gson.Gson;

import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.network.view.AbilityTargetData;
import net.methanium.veiled.server.GameRuleException;

public final class AbilityTargetJson {
    private static final Gson GSON = new Gson();

    private AbilityTargetJson() {}

    public static String encode(AbilityTarget target) {
        return GSON.toJson(AbilityTargetData.from(target));
    }

    public static AbilityTarget decode(String json) {
        try {
            AbilityTargetData data = GSON.fromJson(json, AbilityTargetData.class);
            if (data == null) throw new GameRuleException("Missing ability target");
            return data.toDomain();
        } catch (GameRuleException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new GameRuleException("Invalid ability target");
        }
    }
}
