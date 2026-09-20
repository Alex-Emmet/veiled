package net.methanium.veiled.client.hud;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.methanium.veiled.client.mixin.OptionsAccessor;

import java.util.Arrays;
import java.util.Set;

public final class KeybindTweaks {

    private static final Set<String> REMOVED_KEYBINDS = Set.of(
            "key.advancements",
            "key.saveToolbarActivator",
            "key.loadToolbarActivator"
    );

    private KeybindTweaks() {}

    public static void init() {
        Minecraft client = Minecraft.getInstance();
        Options options = client.options;

        KeyMapping[] mappings = options.keyMappings;

        for (KeyMapping mapping : mappings) {
            if (shouldRemove(mapping)) {
                mapping.setKey(InputConstants.UNKNOWN);
            }
        }

        KeyMapping[] filtered = Arrays.stream(mappings)
                .filter(mapping -> !shouldRemove(mapping))
                .toArray(KeyMapping[]::new);

        ((OptionsAccessor) options).setKeyMappings(filtered);

        KeyMapping.resetMapping();
    }

    private static boolean shouldRemove(KeyMapping mapping) {
        return REMOVED_KEYBINDS.contains(mapping.getName());
    }
}
