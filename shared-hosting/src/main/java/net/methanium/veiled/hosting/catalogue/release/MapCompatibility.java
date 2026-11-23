package net.methanium.veiled.hosting.catalogue.release;

import java.util.List;

public record MapCompatibility(String minecraftVersion, int mapSchema, int acousticFormat, int navigationFormat,
        String movementProfile, String veiledBuildFingerprint, String registryProfileFingerprint, List<String> requiredStemIds) {
    public record Mismatch(String category,String required,String installed) {}
    // Build and content fingerprints describe provenance, not the serialized map formats.
    public boolean canLoadOn(MapCompatibility installed) {
        return minecraftVersion.equals(installed.minecraftVersion) && canLoadSchemaOn(installed)
            && acousticFormat==installed.acousticFormat && canLoadNavigationOn(installed)
            && movementProfile.equals(installed.movementProfile) && requiredStemIds.equals(installed.requiredStemIds);
    }
    public List<Mismatch> mismatches(MapCompatibility installed) {
        var result=new java.util.ArrayList<Mismatch>();
        if (!minecraftVersion.equals(installed.minecraftVersion)) result.add(new Mismatch("minecraft",minecraftVersion,installed.minecraftVersion));
        if (!canLoadSchemaOn(installed)) result.add(new Mismatch("map_schema",Integer.toString(mapSchema),Integer.toString(installed.mapSchema)));
        if (acousticFormat!=installed.acousticFormat) result.add(new Mismatch("acoustics",Integer.toString(acousticFormat),Integer.toString(installed.acousticFormat)));
        if (!canLoadNavigationOn(installed)) result.add(new Mismatch("navigation",Integer.toString(navigationFormat),Integer.toString(installed.navigationFormat)));
        if (!movementProfile.equals(installed.movementProfile)) result.add(new Mismatch("movement",movementProfile,installed.movementProfile));
        if (!veiledBuildFingerprint.equals(installed.veiledBuildFingerprint)) result.add(new Mismatch("build",veiledBuildFingerprint,installed.veiledBuildFingerprint));
        if (!registryProfileFingerprint.equals(installed.registryProfileFingerprint)) result.add(new Mismatch(
            registryProfileFingerprint.startsWith(MapContentProfile.PREFIX)?"content":"legacy_mods",registryProfileFingerprint,installed.registryProfileFingerprint));
        if (!requiredStemIds.equals(installed.requiredStemIds)) result.add(new Mismatch("stems",String.join(", ",requiredStemIds),String.join(", ",installed.requiredStemIds)));
        return List.copyOf(result);
    }

    private boolean canLoadSchemaOn(MapCompatibility installed) {
        return mapSchema == installed.mapSchema || mapSchema == 9 && installed.mapSchema == 10;
    }

    private boolean canLoadNavigationOn(MapCompatibility installed) {
        return navigationFormat == installed.navigationFormat || navigationFormat == 3 && installed.navigationFormat == 4
            || (navigationFormat == 3 || navigationFormat == 4) && installed.navigationFormat == 5;
    }

    public MapCompatibility withNavigationFormat(int format) {
        return new MapCompatibility(minecraftVersion, mapSchema, acousticFormat, format, movementProfile,
            veiledBuildFingerprint, registryProfileFingerprint, requiredStemIds);
    }
    public MapCompatibility {
        for (String value : new String[] {minecraftVersion, movementProfile, veiledBuildFingerprint, registryProfileFingerprint}) {
            if (value == null || value.isBlank() || value.length() > 256
                    || value.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Invalid map contract");
        }
        if (mapSchema <= 0 || acousticFormat <= 0 || navigationFormat <= 0) throw new IllegalArgumentException("Invalid format");
        requiredStemIds = List.copyOf(requiredStemIds);
        if (requiredStemIds.isEmpty() || requiredStemIds.size() > 64 || requiredStemIds.stream().distinct().count() != requiredStemIds.size()
                || requiredStemIds.stream().anyMatch(id -> id == null || id.length() > 256 || !id.matches("[a-z0-9_.-]+:[a-z0-9/._-]+"))) {
            throw new IllegalArgumentException("Invalid required stems");
        }
    }
}
