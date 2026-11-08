package net.methanium.veiled.hosting;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.acoustic.AcousticTopologyCodec;
import net.methanium.veiled.hosting.catalogue.MapCompatibility;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.navigation.*;

public final class HostCompatibility {
    private static final MapCompatibility BASE=load();
    private HostCompatibility() {}
    public static MapCompatibility current(List<String> stems) {
        return new MapCompatibility(BASE.minecraftVersion(),BASE.mapSchema(),BASE.acousticFormat(),BASE.navigationFormat(),BASE.movementProfile(),
            BASE.veiledBuildFingerprint(),BASE.registryProfileFingerprint(),stems);
    }
    private static MapCompatibility load() {
        try (var input = HostCompatibility.class.getResourceAsStream("/veiled-host-build.properties")) {
            if (input == null) throw new IllegalStateException("Missing host build fingerprint");
            var build = new Properties(); build.load(input);
            String mods = FabricLoader.getInstance().getAllMods().stream()
                .map(mod -> mod.getMetadata().getId() + ":" + mod.getMetadata().getVersion().getFriendlyString()).sorted()
                .collect(java.util.stream.Collectors.joining("\n"));
            String registry = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mods.getBytes(StandardCharsets.UTF_8)));
            return new MapCompatibility(net.minecraft.SharedConstants.getCurrentVersion().name(), MapDefinition.CURRENT_SCHEMA,
                AcousticTopologyCodec.FORMAT_VERSION, NavigationArtifactCodec.FORMAT_VERSION, NavigationGraph.STANDARD_PLAYER,
                Objects.requireNonNull(build.getProperty("fingerprint")), registry, List.of("minecraft:overworld"));
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException failure) { throw new IllegalStateException("Cannot identify host profile", failure); }
    }
}
