package net.methanium.veiled.compat;

import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

public final class IrisAdapterCompatibility implements PreLaunchEntrypoint {
    public static boolean supported() {
        return FabricLoader.getInstance().getModContainer("iris")
            .map(mod -> mod.getMetadata().getVersion().getFriendlyString().equals(qualifiedVersion()))
            .orElse(false);
    }

    @Override public void onPreLaunch() {
        var loader = FabricLoader.getInstance();
        if (loader.getEnvironmentType() != EnvType.CLIENT) return;

        loader.getModContainer("iris").ifPresent(mod -> {
            String installed = mod.getMetadata().getVersion().getFriendlyString();
            String qualified = qualifiedVersion();
            if (!qualified.equals(installed)) {
                throw new IllegalStateException("Veiled supports Iris " + qualified + ". Installed Iris: " + installed);
            }
        });
    }

    private static String qualifiedVersion() {
        return FabricLoader.getInstance().getModContainer("veiled").orElseThrow().getMetadata()
            .getCustomValue("veiled:iris_adapter_version").getAsString();
    }
}
