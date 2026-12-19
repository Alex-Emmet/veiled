package net.methanium.veiled.hosting.catalogue.release;

import java.util.List;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;

public record MapCompatibility(String minecraftVersion, int mapSchema, int acousticFormat, int navigationFormat,
        String movementProfile, String veiledBuildFingerprint, String registryProfileFingerprint, List<String> requiredStemIds,
        Integer runtimePreparationFormat, Integer productRevisionFormat) {
    public static final int PRODUCT_REVISION_FORMAT = 1;
    public static final String LEGACY_MOVEMENT_PROFILE = "standing-player-0.6x1.8-v5";
    public static final String SPARSE_JUMP_MOVEMENT_PROFILE = "standing-player-0.6x1.8-v6";
    public static final int SPARSE_JUMP_NAVIGATION_FORMAT = 13;
    public static final int CORRIDOR_PROOF_NAVIGATION_FORMAT = 14;
    public static final int NODE_GATE_PROOF_NAVIGATION_FORMAT = 15;
    public static final int CORRIDOR_ENVELOPE_NAVIGATION_FORMAT = 16;
    public static final int ALL_APPROACHES_NAVIGATION_FORMAT = 17;
    public static final int INDEXED_CORRIDOR_ENVELOPE_NAVIGATION_FORMAT = 18;
    public record Mismatch(String category,String required,String installed) {}

    public MapCompatibility(String minecraftVersion, int mapSchema, int acousticFormat, int navigationFormat,
            String movementProfile, String veiledBuildFingerprint, String registryProfileFingerprint, List<String> requiredStemIds) {
        this(minecraftVersion, mapSchema, acousticFormat, navigationFormat, movementProfile, veiledBuildFingerprint,
            registryProfileFingerprint, requiredStemIds, null);
    }

    public MapCompatibility(String minecraftVersion, int mapSchema, int acousticFormat, int navigationFormat,
            String movementProfile, String veiledBuildFingerprint, String registryProfileFingerprint, List<String> requiredStemIds,
            Integer runtimePreparationFormat) {
        this(minecraftVersion, mapSchema, acousticFormat, navigationFormat, movementProfile, veiledBuildFingerprint,
            registryProfileFingerprint, requiredStemIds, runtimePreparationFormat, null);
    }

    // Build and content fingerprints describe provenance, not the serialized map formats.
    public boolean canLoadOn(MapCompatibility installed) {
        return minecraftVersion.equals(installed.minecraftVersion) && canLoadSchemaOn(installed)
            && canLoadAcousticsOn(installed) && canLoadNavigationOn(installed)
            && canLoadMovementOn(installed) && canLoadRuntimePreparationOn(installed)
            && canLoadProductRevisionsOn(installed) && requiredStemIds.equals(installed.requiredStemIds);
    }
    public List<Mismatch> mismatches(MapCompatibility installed) {
        var result=new java.util.ArrayList<Mismatch>();
        if (!minecraftVersion.equals(installed.minecraftVersion)) result.add(new Mismatch("minecraft",minecraftVersion,installed.minecraftVersion));
        if (!canLoadSchemaOn(installed)) result.add(new Mismatch("map_schema",Integer.toString(mapSchema),Integer.toString(installed.mapSchema)));
        if (!canLoadAcousticsOn(installed)) result.add(new Mismatch("acoustics",Integer.toString(acousticFormat),Integer.toString(installed.acousticFormat)));
        if (!canLoadNavigationOn(installed)) result.add(new Mismatch("navigation",Integer.toString(navigationFormat),Integer.toString(installed.navigationFormat)));
        if (!canLoadMovementOn(installed)) result.add(new Mismatch("movement",movementProfile,installed.movementProfile));
        if (!canLoadRuntimePreparationOn(installed)) result.add(new Mismatch("runtime_preparation",
            runtimePreparationFormat.toString(), java.util.Objects.toString(installed.runtimePreparationFormat, "absent")));
        if (!canLoadProductRevisionsOn(installed)) result.add(new Mismatch("product_revisions",
            productRevisionFormat.toString(), java.util.Objects.toString(installed.productRevisionFormat, "absent")));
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
            veiledBuildFingerprint, registryProfileFingerprint, requiredStemIds, runtimePreparationFormat, productRevisionFormat);
    }

    private boolean canLoadNavigationOn(MapCompatibility installed) {
        if (navigationFormat == CORRIDOR_PROOF_NAVIGATION_FORMAT || navigationFormat == NODE_GATE_PROOF_NAVIGATION_FORMAT)
            return false;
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
            case SPARSE_JUMP_NAVIGATION_FORMAT -> navigationFormat >= 8 && navigationFormat <= 12;
            case CORRIDOR_ENVELOPE_NAVIGATION_FORMAT, ALL_APPROACHES_NAVIGATION_FORMAT ->
                navigationFormat >= 8 && navigationFormat <= SPARSE_JUMP_NAVIGATION_FORMAT;
            case INDEXED_CORRIDOR_ENVELOPE_NAVIGATION_FORMAT ->
                navigationFormat >= 8 && navigationFormat <= SPARSE_JUMP_NAVIGATION_FORMAT
                    || navigationFormat == CORRIDOR_ENVELOPE_NAVIGATION_FORMAT
                    || navigationFormat == ALL_APPROACHES_NAVIGATION_FORMAT;
            default -> false;
        };
    }

    private boolean canLoadMovementOn(MapCompatibility installed) {
        if (installed.navigationFormat == SPARSE_JUMP_NAVIGATION_FORMAT
                && SPARSE_JUMP_MOVEMENT_PROFILE.equals(installed.movementProfile)
                || corridorEnvelopeFormat(installed.navigationFormat)
                || installed.navigationFormat == ALL_APPROACHES_NAVIGATION_FORMAT) {
            var required = sparseJumpMovement(navigationFormat) ? SPARSE_JUMP_MOVEMENT_PROFILE : LEGACY_MOVEMENT_PROFILE;
            return SPARSE_JUMP_MOVEMENT_PROFILE.equals(installed.movementProfile) && required.equals(movementProfile);
        }
        return movementProfile.equals(installed.movementProfile);
    }

    public MapCompatibility withNavigationFormat(int format) {
        String movement = movementProfile;
        if (sparseJumpMovement(format) && LEGACY_MOVEMENT_PROFILE.equals(movementProfile)) movement = SPARSE_JUMP_MOVEMENT_PROFILE;
        else if (format < SPARSE_JUMP_NAVIGATION_FORMAT && SPARSE_JUMP_MOVEMENT_PROFILE.equals(movementProfile)) movement = LEGACY_MOVEMENT_PROFILE;
        return new MapCompatibility(minecraftVersion, mapSchema, acousticFormat, format, movement,
            veiledBuildFingerprint, registryProfileFingerprint, requiredStemIds, runtimePreparationFormat, productRevisionFormat);
    }

    public static boolean authoredProofFormat(int format) {
        return format == CORRIDOR_PROOF_NAVIGATION_FORMAT || format == NODE_GATE_PROOF_NAVIGATION_FORMAT
            || corridorEnvelopeFormat(format);
    }

    public static boolean corridorEnvelopeFormat(int format) {
        return format == CORRIDOR_ENVELOPE_NAVIGATION_FORMAT || format == INDEXED_CORRIDOR_ENVELOPE_NAVIGATION_FORMAT;
    }

    public static boolean sparseJumpMovement(int format) {
        return format == SPARSE_JUMP_NAVIGATION_FORMAT || format == ALL_APPROACHES_NAVIGATION_FORMAT || authoredProofFormat(format);
    }

    public MapCompatibility withRuntimePreparationFormat(Integer format) {
        return new MapCompatibility(minecraftVersion, mapSchema, acousticFormat, navigationFormat, movementProfile,
            veiledBuildFingerprint, registryProfileFingerprint, requiredStemIds, format, productRevisionFormat);
    }

    public MapCompatibility withProductRevisionFormat(Integer format) {
        return new MapCompatibility(minecraftVersion, mapSchema, acousticFormat, navigationFormat, movementProfile,
            veiledBuildFingerprint, registryProfileFingerprint, requiredStemIds, runtimePreparationFormat, format);
    }

    private boolean canLoadProductRevisionsOn(MapCompatibility installed) {
        return productRevisionFormat == null || productRevisionFormat.equals(installed.productRevisionFormat);
    }

    private boolean canLoadRuntimePreparationOn(MapCompatibility installed) {
        return runtimePreparationFormat == null || runtimePreparationFormat.equals(installed.runtimePreparationFormat);
    }

    public MapCompatibility {
        for (String value : new String[] {minecraftVersion, movementProfile, veiledBuildFingerprint, registryProfileFingerprint}) {
            if (value == null || value.isBlank() || value.length() > 256
                    || value.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Invalid map contract");
        }
        if (mapSchema <= 0 || acousticFormat <= 0 || navigationFormat <= 0
                || runtimePreparationFormat != null && runtimePreparationFormat <= 0
                || productRevisionFormat != null && productRevisionFormat <= 0) throw new IllegalArgumentException("Invalid format");
        requiredStemIds = List.copyOf(requiredStemIds);
        if (requiredStemIds.isEmpty() || requiredStemIds.size() > 64 || requiredStemIds.stream().distinct().count() != requiredStemIds.size()
                || requiredStemIds.stream().anyMatch(id -> id == null || id.length() > 256 || !id.matches("[a-z0-9_.-]+:[a-z0-9/._-]+"))) {
            throw new IllegalArgumentException("Invalid required stems");
        }
    }
}
