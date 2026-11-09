package net.methanium.veiled.map.packageio;

import java.util.Objects;
import net.methanium.veiled.hosting.catalogue.*;

public record PackageProvenance(int schema,MapFamilyKey family,InstalledMapSelection selection,String releaseId) {
    public PackageProvenance {
        Objects.requireNonNull(family);Objects.requireNonNull(selection);PackagePaths.requireId(releaseId);
        if(schema!=1 || !family.mapId().equals(selection.mapId()))throw new IllegalArgumentException("Invalid package provenance");
    }
}
