package net.methanium.veiled.config.json;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonSerializer;
import java.lang.reflect.Type;
import net.methanium.veiled.game.items.economy.ShopPricePolicy;

public final class ShopPricePolicyJson {
    private ShopPricePolicyJson() {}

    public static GsonBuilder configure(GsonBuilder builder) {
        return builder
            .registerTypeAdapter(ShopPricePolicy.class, (JsonSerializer<ShopPricePolicy>) (policy, type, context) -> {
                var json = context.serialize(policy, policy.getClass()).getAsJsonObject();
                json.addProperty("type", policy instanceof ShopPricePolicy.Fixed ? "fixed" : "daily_range");
                return json;
            })
            .registerTypeAdapter(ShopPricePolicy.class, (JsonDeserializer<ShopPricePolicy>) ShopPricePolicyJson::decode);
    }

    public static ShopPricePolicy decode(JsonElement json, Type type, JsonDeserializationContext context) {
        var value = json.getAsJsonObject();
        if (!value.has("type") && value.has("amount")) {
            return context.deserialize(value, ShopPricePolicy.Fixed.class);
        }
        if (!value.has("type") && value.has("base")) {
            return context.deserialize(value, ShopPricePolicy.DailyRange.class);
        }
        if (!value.has("type") || !value.get("type").isJsonPrimitive()) {
            throw new JsonParseException("Missing shop price policy type");
        }
        return switch (value.get("type").getAsString()) {
            case "fixed" -> context.deserialize(value, ShopPricePolicy.Fixed.class);
            case "daily_range" -> context.deserialize(value, ShopPricePolicy.DailyRange.class);
            default -> throw new JsonParseException("Unknown shop price policy");
        };
    }
}
