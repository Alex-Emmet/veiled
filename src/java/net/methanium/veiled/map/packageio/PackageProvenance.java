package net.methanium.veiled.map.packageio;

import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;

import java.util.Objects;
import net.methanium.veiled.hosting.catalogue.*;

public record PackageProvenance(int schema,MapFamilyKey family,InstalledMapSelection selection,String releaseId) {
    public PackageProvenance {
        Objects.requireNonNull(family);Objects.requireNonNull(selection);PackagePaths.requireId(releaseId);
        if(schema!=1 || !family.mapId().equals(selection.mapId()))throw new IllegalArgumentException("Invalid package provenance");
    }
}
