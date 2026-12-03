package net.methanium.veiled.map.persistence;

import net.methanium.veiled.map.persistence.PathSourceRepository.Cell;
import net.methanium.veiled.map.persistence.PathSourceRepository.PositionedLink;

public final class PathLinkCell {
    private PathLinkCell() {}

    public static boolean intersects(Cell cell, PositionedLink link) {
        var from = link.from();
        var to = link.to();
        var range = new double[]{0, 1};
        return clip(range, cell.x(), from.x(), to.x()) && clip(range, cell.y(), from.y(), to.y())
            && clip(range, cell.z(), from.z(), to.z());
    }

    private static boolean clip(double[] range, long cell, double from, double to) {
        double min = (double) cell * Cell.SIZE;
        double max = ((double) cell + 1) * Cell.SIZE;
        return clip(range, from, to, min, max);
    }

    public static boolean clip(double[] range, double from, double to, double min, double max) {
        if (from == to) return min <= from && from <= max;

        double start = (min - from) / (to - from);
        double end = (max - from) / (to - from);
        range[0] = Math.max(range[0], Math.min(start, end));
        range[1] = Math.min(range[1], Math.max(start, end));
        return range[0] <= range[1];
    }
}
