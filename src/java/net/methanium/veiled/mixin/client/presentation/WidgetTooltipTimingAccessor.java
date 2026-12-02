package net.methanium.veiled.mixin.client.presentation;

import java.time.Duration;
import net.minecraft.client.gui.components.WidgetTooltipHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(WidgetTooltipHolder.class)
public interface WidgetTooltipTimingAccessor {
    @Accessor("wasDisplayed") boolean veiled$wasDisplayed();
    @Accessor("displayStartTime") long veiled$displayStartTime();
    @Accessor("delay") Duration veiled$delay();
}
