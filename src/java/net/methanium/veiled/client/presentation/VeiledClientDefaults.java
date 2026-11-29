package net.methanium.veiled.client.presentation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.Veiled;
import net.minecraft.client.Options;
import net.minecraft.client.NarratorStatus;
import net.minecraft.sounds.SoundSource;

public final class VeiledClientDefaults {
    private static final Path MARKER = FabricLoader.getInstance().getConfigDir()
        .resolve("veiled/client-defaults-v1.applied");

    private VeiledClientDefaults() {}

    // Called before Minecraft starts audio or constructs its narrator.
    public static void applyIfNeeded(Options options) {
        if (Files.exists(MARKER)) return;

        options.narrator().set(NarratorStatus.OFF);
        options.narratorHotkey().set(false);
        options.getSoundSourceOptionInstance(SoundSource.MUSIC).set(0.0);
        options.save();

        try {
            Files.createDirectories(MARKER.getParent());
            Files.createFile(MARKER);
        } catch (IOException exception) {
            Veiled.LOGGER.warn("Could not record Veiled client defaults", exception);
        }
    }
}
