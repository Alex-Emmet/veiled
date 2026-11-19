package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;

public record CartographyRegionDraft(
    String name,
    int minX,
    int minY,
    int minZ,
    int maxX,
    int maxY,
    int maxZ,
    int priority,
    List<MapPoint> footprint
) {
    public CartographyRegionDraft {
        footprint = List.copyOf(footprint);
    }

    public static CartographyRegionDraft parse(Map<String, String> values) {
        return new CartographyRegionDraft(
            values.get("screen.veiled.cartography.region_name"),
            integer(values, "min_x"), integer(values, "min_y"), integer(values, "min_z"),
            integer(values, "max_x"), integer(values, "max_y"), integer(values, "max_z"),
            integer(values, "priority"), vertices(values.get("screen.veiled.cartography.footprint"))
        );
    }

    public MapWorldRegion toRegion(String id) {
        MapWorldRegion region = new MapWorldRegion(id, name, minX, minY, minZ, maxX, maxY, maxZ, priority, footprint);
        if (!CartographyValidator.validRegion(region)) throw new IllegalArgumentException("Invalid world region");
        return region;
    }

    private static int integer(Map<String, String> values, String key) {
        return Integer.parseInt(values.get("screen.veiled.cartography." + key));
    }

    private static List<MapPoint> vertices(String value) {
        if (value == null || value.isBlank()) return List.of();
        List<MapPoint> points = new ArrayList<>();
        for (String pair : value.split(";")) {
            String[] coordinates = pair.trim().split(",");
            if (coordinates.length != 2) throw new IllegalArgumentException("Enter X,Z pairs separated by semicolons");
            points.add(new MapPoint(Double.parseDouble(coordinates[0].trim()), Double.parseDouble(coordinates[1].trim())));
        }
        return new PolygonArea(points).vertices();
    }
}
