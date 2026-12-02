package net.methanium.veiled.hosting.catalogue.release;

import java.util.List;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;

public record MapCompatibility(String minecraftVersion, int mapSchema, int acousticFormat, int navigationFormat,
        String movementProfile, String veiledBuildFingerprint, String registryProfileFingerprint, List<String> requiredStemIds) {
    public record Mismatch(String category,String required,String installed) {}
    // Build and content fingerprints describe provenance, not the serialized map formats.
    public boolean canLoadOn(MapCompatibility installed) {
        return minecraftVersion.equals(installed.minecraftVersion) && canLoadSchemaOn(installed)
            && canLoadAcousticsOn(installed) && canLoadNavigationOn(installed)
            && movementProfile.equals(installed.movementProfile) && requiredStemIds.equals(installed.requiredStemIds);
    }
    public List<Mismatch> mismatches(MapCompatibility installed) {
        var result=new java.util.ArrayList<Mismatch>();
        if (!minecraftVersion.equals(installed.minecraftVersion)) result.add(new Mismatch("minecraft",minecraftVersion,installed.minecraftVersion));
        if (!canLoadSchemaOn(installed)) result.add(new Mismatch("map_schema",Integer.toString(mapSchema),Integer.toString(installed.mapSchema)));
        if (!canLoadAcousticsOn(installed)) result.add(new Mismatch("acoustics",Integer.toString(acousticFormat),Integer.toString(installed.acousticFormat)));
        if (!canLoadNavigationOn(installed)) result.add(new Mismatch("navigation",Integer.toString(navigationFormat),Integer.toString(installed.navigationFormat)));
        if (!movementProfile.equals(installed.movementProfile)) result.add(new Mismatch("movement",movementProfile,installed.movementProfile));
        if (!veiledBuildFingerprint.equals(installed.veiledBuildFingerprint)) result.add(new Mismatch("build",veiledBuildFingerprint,installed.veiledBuildFingerprint));
        if (!registryProfileFingerprint.equals(installed.registryProfileFingerprint)) result.add(new Mismatch(
            registryProfileFingerprint.startsWith(MapContentProfile.PREFIX)?"content":"legacy_mods",registryProfileFingerprint,installed.registryProfileFingerprint));
        if (!requiredStemIds.equals(installed.requiredStemIds)) result.add(new Mismatch("stems",String.join(", ",requiredStemIds),String.join(", ",installed.requiredStemIds)));
        return List.copyOf(result);
    }

    private boolean canLoadSchemaOn(MapCompatibility installed) {
        if (mapSchema == installed.mapSchema) return true;
        return switch (installed.mapSchema) {
            case 10 -> mapSchema == 9;
            case 11 -> mapSchema == 9 || mapSchema == 10;
            case CartographyArchiveRef.MAP_SCHEMA -> mapSchema == 9 || mapSchema == 10 || mapSchema == 11;
            default -> false;
        };
    }

    private boolean canLoadAcousticsOn(MapCompatibility installed) {
        return acousticFormat == installed.acousticFormat || installed.acousticFormat == 12 && acousticFormat == 11;
    }

    public MapCompatibility withAcousticFormat(int format) {
        return new MapCompatibility(minecraftVersion, mapSchema, format, navigationFormat, movementProfile,
            veiledBuildFingerprint, registryProfileFingerprint, requiredStemIds);
    }

    private boolean canLoadNavigationOn(MapCompatibility installed) {
        if (navigationFormat == installed.navigationFormat) return true;
        return switch (installed.navigationFormat) {
            case 4 -> navigationFormat == 3;
            case 5 -> navigationFormat == 3 || navigationFormat == 4;
            case 6 -> navigationFormat == 3 || navigationFormat == 4 || navigationFormat == 5 || navigationFormat == 7;
            case 7 -> navigationFormat == 3 || navigationFormat == 4 || navigationFormat == 5;
            case 9 -> navigationFormat == 8;
            case 10 -> navigationFormat == 8 || navigationFormat == 9;
            case 11 -> navigationFormat == 8 || navigationFormat == 9 || navigationFormat == 10;
            case 12 -> navigationFormat >= 8 && navigationFormat <= 11;
            default -> false;
        };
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
