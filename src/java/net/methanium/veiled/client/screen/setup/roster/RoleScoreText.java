package net.methanium.veiled.client.screen.setup.roster;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

public final class RoleScoreText {
    private RoleScoreText() {}

    public static MutableComponent metric(String metric, Object value) {
        return Component.translatable("screen.veiled.role." + metric, value).withStyle(style ->
            style.withHoverEvent(new HoverEvent.ShowText(Component.translatable("tooltip.veiled.role." + metric))));
    }
}
