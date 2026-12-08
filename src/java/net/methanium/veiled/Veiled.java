package net.methanium.veiled;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.server.connection.*;

import net.fabricmc.api.ModInitializer;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.methanium.veiled.command.VeiledCommands;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticChunkEvents;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.content.ContentValidator;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.mechanics.status.StatusRegistry;
import net.methanium.veiled.config.presets.PresetRegistry;
import net.methanium.veiled.network.VeiledNetworking;
import net.methanium.veiled.server.connection.PlayerRestrictionHooks;
import net.methanium.veiled.server.ServerRuntime;

public final class Veiled implements ModInitializer {
    public static final String MOD_ID = "veiled";

    public static final Logger LOGGER =
        LoggerFactory.getLogger(MOD_ID);

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }

    @Override
    public void onInitialize() {
        net.methanium.veiled.telemetry.TelemetryHub.initialize();
        try {
        net.methanium.veiled.block.VeiledBlocks.initialize();
        net.methanium.veiled.item.VeiledItems.initialize();
        net.methanium.veiled.item.VeiledMenuTypes.initialize();
        VeiledSounds.initialize();
        net.methanium.veiled.infrastructure.world.preparation.WorldPreparationService.initialize();
        StatusRegistry.initialize();
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        PresetRegistry.initialize();
        ContentValidator.validate();

        VeiledNetworking.registerPayloadTypes();
        VeiledNetworking.registerServerReceivers();

        VeiledCommands.register();
        PlayerRestrictionHooks.register();
        ServerRuntime.register();
        AcousticChunkEvents.register();
        net.methanium.veiled.map.runtime.EditorWorldMutationTracker.registerChunkReadiness();

        LOGGER.info("Veiled initialized");
        } catch (RuntimeException | LinkageError failure) {
            net.methanium.veiled.telemetry.TelemetryHub.reportFailure("process.initialization_failed",
                net.methanium.veiled.telemetry.CaptureOrigin.TERMINAL_INITIALIZATION_FAILURE, java.util.Map.of("component", "process"), failure, null);
            throw failure;
        }
    }
}
