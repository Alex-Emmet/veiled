package net.methanium.veiled.infrastructure.navigation.geometry;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


public final class NavigationSampling {
    private NavigationSampling() {}
    public static long columnKey(double x, double z) {
        return ((long) (int) Math.round(x * 2) << 32) | ((int) Math.round(z * 2) & 0xffffffffL);
    }
    public static double x(long key) { return (int) (key >> 32) / 2.0; }
    public static double z(long key) { return (int) key / 2.0; }
}
