package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.model.WorldXZ;

final class CartographyCalibrationState {
    record Sample(WorldXZ world, MapPoint map) {}

    private final List<Sample> calibration = new ArrayList<>();
    private final List<Sample> verification = new ArrayList<>();
    private boolean advanced;
    private MapProjection preview;

    List<Sample> calibrationSamples() { return List.copyOf(calibration); }
    List<Sample> verificationSamples() { return List.copyOf(verification); }
    boolean advanced() { return advanced; }
    void setAdvanced(boolean value) { advanced = value; reset(); }
    MapProjection preview() { return preview; }

    boolean hasWorld(WorldXZ world) {
        return calibration.stream().anyMatch(sample -> sample.world().equals(world));
    }

    int sampleCount() { return calibration.size(); }
    int requiredSamples() { return advanced ? 3 : 2; }

    List<WorldXZ> calibrationWorlds(WorldXZ next) {
        var result = new ArrayList<WorldXZ>();
        calibration.forEach(sample -> result.add(sample.world()));
        result.add(next);
        return result;
    }

    List<MapPoint> calibrationPoints(MapPoint next) {
        var result = new ArrayList<MapPoint>();
        calibration.forEach(sample -> result.add(sample.map()));
        result.add(next);
        return result;
    }

    void addCalibration(WorldXZ world, MapPoint map, MapProjection candidate) {
        calibration.add(new Sample(world, map));
        if (calibration.size() == requiredSamples()) preview = candidate;
    }

    void addVerification(WorldXZ world, MapPoint map) {
        verification.add(new Sample(world, map));
    }

    void reset() {
        calibration.clear();
        verification.clear();
        preview = null;
    }
}
