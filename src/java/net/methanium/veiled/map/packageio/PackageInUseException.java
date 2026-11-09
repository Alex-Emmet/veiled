package net.methanium.veiled.map.packageio;

public final class PackageInUseException extends java.io.IOException {
    public PackageInUseException(){super("Package has active source leases");}
}
