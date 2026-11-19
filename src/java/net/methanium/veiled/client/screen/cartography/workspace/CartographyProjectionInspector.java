package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.cartography.editing.CartographyEdits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.model.WorldXZ;
import net.minecraft.network.chat.Component;

final class CartographyProjectionInspector {
    private final ProjectionInspectorContext ui;
    private final CartographyCalibrationState calibration = new CartographyCalibrationState();
    private boolean calibrating;
    private WorldXZ capturedWorld;

    CartographyProjectionInspector(ProjectionInspectorContext ui) { this.ui = ui; }

    void build() {
        MapPage page = ui.page();
        if (page == null) return;
        MapProjection projection = page.projection();
        long revision = ui.cartographyRevision();
        var center = ui.fields().bind(new CartographyEditorForms.FormKey(page.id(), "PROJECTION_CENTER", null), projection, revision);
        var coverage = ui.fields().bind(new CartographyEditorForms.FormKey(page.id(), "PROJECTION_COVERAGE", null), projection, revision);
        var scale = ui.fields().bind(new CartographyEditorForms.FormKey(page.id(), "PROJECTION_SCALE", null), projection, revision);

        WorldXZ centerPoint = projection.unproject(new MapPoint(page.width() / 2.0, page.height() / 2.0));
        center.field("screen.veiled.cartography.world_center_x", Double.toString(centerPoint.x()), 32,
            CartographyProjectionInspector::finite);
        center.field("screen.veiled.cartography.world_center_z", Double.toString(centerPoint.z()), 32,
            CartographyProjectionInspector::finite);
        WorldXZ player = ui.playerWorld();
        if (player != null) ui.action("screen.veiled.cartography.center_on_player", () -> {
            center.set("screen.veiled.cartography.world_center_x", Double.toString(player.x()));
            center.set("screen.veiled.cartography.world_center_z", Double.toString(player.z()));
            ui.rebuild();
        });
        ui.action("screen.veiled.cartography.apply_center", () -> ui.checked(() -> center.apply(
            new MapEditorAction.SetPageProjection(page.id(), centeredOn(page,
                center.decimal("screen.veiled.cartography.world_center_x"),
                center.decimal("screen.veiled.cartography.world_center_z"))), () -> {})));

        coverage.field("screen.veiled.cartography.coverage_factor", "1", 16,
            value -> finite(value) && Double.parseDouble(value) > 0);
        ui.action("screen.veiled.cartography.apply_coverage", () -> ui.checked(() -> coverage.apply(
            new MapEditorAction.SetPageProjection(page.id(), scaleWorldCoverage(page,
                coverage.decimal("screen.veiled.cartography.coverage_factor"))), () -> {})));

        if (player != null) {
            MapPoint projected = projection.project(player.x(), player.z());
            ui.caption("X/Z %.1f, %.1f".formatted(player.x(), player.z()));
            ui.caption("Pixel %.1f, %.1f".formatted(projected.x(), projected.y()));
            ui.caption(Component.translatable(CartographyValidator.inside(page, projected)
                ? "screen.veiled.cartography.position_inside"
                : "screen.veiled.cartography.position_outside").getString());
            ui.action("screen.veiled.cartography.center_marker", () -> ui.centerCanvas(projected));
            ui.action("screen.veiled.cartography.center_origin", () -> ui.checked(() -> {
                MapProjection next = new MapProjection(player.x(), player.z(), page.width() / 2.0,
                    page.height() / 2.0, projection.scaleX(), projection.scaleY(),
                    projection.shearX(), projection.shearY());
                CartographyValidator.requireValidProjection(next);
                ui.submitAction(new MapEditorAction.SetPageProjection(page.id(), next));
            }));
        }

        scale.field("screen.veiled.cartography.blocks_per_pixel",
            Double.toString(1 / Math.hypot(projection.scaleX(), projection.shearY())), 24,
            value -> finite(value) && Double.parseDouble(value) > 0);
        String orientationKey = "screen.veiled.cartography.orientation";
        scale.values().putIfAbsent(orientationKey, Integer.toString(Math.floorMod(
            (int) Math.round(Math.toDegrees(Math.atan2(projection.shearY(), projection.scaleX())) / 90) * 90, 360)));
        String direction = switch (Integer.parseInt(scale.value(orientationKey))) {
            case 90 -> "west";
            case 180 -> "south";
            case 270 -> "east";
            default -> "north";
        };
        ui.action("screen.veiled.cartography." + direction + "_up", () -> {
            scale.set(orientationKey, Integer.toString((Integer.parseInt(scale.value(orientationKey)) + 90) % 360));
            ui.rebuild();
        });
        ui.action("screen.veiled.cartography.apply_scale", () -> ui.checked(() -> {
            double blocks = scale.decimal("screen.veiled.cartography.blocks_per_pixel");
            double angle = Math.toRadians(Integer.parseInt(scale.value(orientationKey)));
            if (!Double.isFinite(blocks) || blocks <= 0) throw new IllegalArgumentException();
            MapProjection next = new MapProjection(projection.originX(), projection.originZ(),
                projection.offsetX(), projection.offsetY(), Math.cos(angle) / blocks,
                Math.cos(angle) / blocks, -Math.sin(angle) / blocks, Math.sin(angle) / blocks);
            CartographyValidator.requireValidProjection(next);
            scale.apply(new MapEditorAction.SetPageProjection(page.id(), next), () -> {});
        }));

        buildCalibration(page, revision);
        if (calibration.advanced()) buildManual(page, revision);
    }

    private void buildCalibration(MapPage page, long revision) {
        ui.action(calibration.advanced() ? "screen.veiled.cartography.calibration_affine"
            : "screen.veiled.cartography.calibration_two", () -> {
                calibration.setAdvanced(!calibration.advanced());
                calibrating = false;
                capturedWorld = null;
                ui.rebuild();
            });
        ui.caption(Component.translatable("screen.veiled.cartography.calibration_pairs",
            calibration.sampleCount(), calibration.requiredSamples()).getString());
        for (var sample : calibration.calibrationSamples()) {
            WorldXZ world = sample.world();
            MapPoint map = sample.map();
            ui.caption("%.1f, %.1f > %.1f, %.1f".formatted(world.x(), world.z(), map.x(), map.y()));
        }
        ui.action(calibration.preview() == null ? "screen.veiled.cartography.use_position"
            : "screen.veiled.cartography.verify_position", this::captureAnchor);
        if (calibration.preview() != null) {
            ui.caption(Component.translatable("screen.veiled.cartography.calibration_preview").getString());
            double shear = Math.hypot(calibration.preview().shearX(), calibration.preview().shearY());
            double xScale = Math.hypot(calibration.preview().scaleX(), calibration.preview().shearY());
            double zScale = Math.hypot(calibration.preview().scaleY(), calibration.preview().shearX());
            ui.caption(Component.translatable(shear > 1e-4
                ? "screen.veiled.cartography.calibration_sheared"
                : "screen.veiled.cartography.calibration_no_shear", shear).getString());
            ui.caption(Component.translatable("screen.veiled.cartography.calibration_scale_ratio", xScale, zScale).getString());
            if (poorCalibrationDistribution())
                ui.caption(Component.translatable("screen.veiled.cartography.calibration_poor_distribution").getString());
            for (var sample : calibration.verificationSamples()) {
                WorldXZ world = sample.world();
                MapPoint observed = sample.map();
                MapPoint projected = calibration.preview().project(world.x(), world.z());
                ui.caption("%.1f, %.1f > %.1f, %.1f: %.2f cells".formatted(world.x(), world.z(), observed.x(),
                    observed.y(), Math.hypot(projected.x() - observed.x(), projected.y() - observed.y())));
            }
            var form = ui.fields().bind(new CartographyEditorForms.FormKey(page.id(), "PROJECTION_CALIBRATION", null),
                page.projection(), revision);
            ui.action("screen.veiled.cartography.apply_calibration", () -> form.apply(
                new MapEditorAction.SetPageProjection(page.id(), calibration.preview()), () -> {
                    reset();
                    ui.rebuild();
                }));
        }
        if (!calibration.calibrationSamples().isEmpty()) {
            ui.action("screen.veiled.cartography.walk_calibration", ui::leaveEditorForCalibration);
            ui.action("gui.cancel", () -> { reset(); ui.rebuild(); });
        }
        if (calibrating) ui.caption(Component.translatable("screen.veiled.cartography.click_calibration").getString());
    }

    private void buildManual(MapPage page, long revision) {
        MapProjection projection = page.projection();
        double[] initial = {projection.originX(), projection.originZ(), projection.offsetX(), projection.offsetY(),
            projection.scaleX(), projection.scaleY(), projection.shearX(), projection.shearY()};
        String[] names = {"origin_x", "origin_z", "offset_x", "offset_y", "scale_x", "scale_y", "shear_x", "shear_y"};
        var form = ui.fields().bind(new CartographyEditorForms.FormKey(page.id(), "PROJECTION_MANUAL", null),
            projection, revision);
        for (int i = 0; i < names.length; i++) {
            form.field("screen.veiled.cartography." + names[i], Double.toString(initial[i]), 32,
                CartographyProjectionInspector::finite);
        }
        ui.action("screen.veiled.cartography.apply", () -> ui.checked(() -> form.apply(
            new MapEditorAction.SetPageProjection(page.id(), manualProjection(form)), () -> {})));
    }

    private void captureAnchor() {
        WorldXZ player = ui.playerWorld();
        if (player == null) return;
        capturedWorld = player;
        calibrating = true;
        ui.rebuild();
    }

    void calibrateAt(MapPoint point) {
        if (!calibrating || capturedWorld == null) return;
        if (calibration.hasWorld(capturedWorld)) throw CartographyValidator.invalid("projection");
        if (calibration.preview() != null) {
            calibration.addVerification(capturedWorld, point);
        } else {
            var worlds = calibration.calibrationWorlds(capturedWorld);
            var points = calibration.calibrationPoints(point);
            MapProjection candidate;
            try {
                candidate = worlds.size() == calibration.requiredSamples() ? MapProjection.calibrate(worlds, points) : null;
            } catch (MapProjection.InvalidProjectionException invalid) {
                throw CartographyValidator.invalid("projection");
            }
            calibration.addCalibration(capturedWorld, point, candidate);
        }
        calibrating = false;
        capturedWorld = null;
        ui.rebuild();
    }

    MapPage previewPage(MapPage authoritativePage) {
        if (authoritativePage == null) return null;
        MapProjection preview = calibration.preview();
        if (preview == null && calibration.advanced()) {
            var form = ui.fields().bind(new CartographyEditorForms.FormKey(authoritativePage.id(), "PROJECTION_MANUAL", null),
                authoritativePage.projection(), ui.cartographyRevision());
            try { preview = manualProjection(form); }
            catch (IllegalArgumentException ignored) { return authoritativePage; }
        }
        if (preview == null) return authoritativePage;
        try { return CartographyEdits.projection(authoritativePage, preview); }
        catch (IllegalArgumentException ignored) { return authoritativePage; }
    }

    boolean calibrating() { return calibrating; }
    boolean advanced() { return calibration.advanced(); }
    MapProjection preview() { return calibration.preview(); }
    java.util.List<CartographyCalibrationState.Sample> calibrationSamples() { return calibration.calibrationSamples(); }
    java.util.List<CartographyCalibrationState.Sample> verificationSamples() { return calibration.verificationSamples(); }

    void reset() {
        calibrating = false;
        capturedWorld = null;
        calibration.reset();
    }

    void cancelCapture() {
        calibrating = false;
        capturedWorld = null;
    }

    private boolean poorCalibrationDistribution() {
        var samples = calibration.calibrationSamples();
        if (!calibration.advanced() || samples.size() != 3) return false;
        WorldXZ a = samples.get(0).world(), b = samples.get(1).world(), c = samples.get(2).world();
        double abX = b.x() - a.x(), abZ = b.z() - a.z();
        double acX = c.x() - a.x(), acZ = c.z() - a.z();
        double area = Math.abs(abX * acZ - acX * abZ);
        double scale = Math.max(Math.hypot(abX, abZ),
            Math.max(Math.hypot(acX, acZ), Math.hypot(c.x() - b.x(), c.z() - b.z())));
        return scale == 0 || area / (scale * scale) < 0.05;
    }

    private static MapProjection centeredOn(MapPage page, double worldX, double worldZ) {
        MapProjection old = page.projection();
        MapPoint current = old.project(worldX, worldZ);
        return new MapProjection(old.originX(), old.originZ(), old.offsetX() + page.width() / 2.0 - current.x(),
            old.offsetY() + page.height() / 2.0 - current.y(), old.scaleX(), old.scaleY(), old.shearX(), old.shearY());
    }

    private static MapProjection scaleWorldCoverage(MapPage page, double factor) {
        if (!Double.isFinite(factor) || factor <= 0) throw new IllegalArgumentException("Invalid world coverage factor");
        MapProjection old = page.projection();
        double centerX = page.width() / 2.0, centerY = page.height() / 2.0;
        MapProjection next = new MapProjection(old.originX(), old.originZ(),
            centerX + (old.offsetX() - centerX) / factor, centerY + (old.offsetY() - centerY) / factor,
            old.scaleX() / factor, old.scaleY() / factor, old.shearX() / factor, old.shearY() / factor);
        CartographyValidator.requireValidProjection(next);
        return next;
    }

    private static MapProjection manualProjection(CartographyInspectorFields.Binding form) {
        MapProjection projection = new MapProjection(form.decimal("screen.veiled.cartography.origin_x"),
            form.decimal("screen.veiled.cartography.origin_z"), form.decimal("screen.veiled.cartography.offset_x"),
            form.decimal("screen.veiled.cartography.offset_y"), form.decimal("screen.veiled.cartography.scale_x"),
            form.decimal("screen.veiled.cartography.scale_y"), form.decimal("screen.veiled.cartography.shear_x"),
            form.decimal("screen.veiled.cartography.shear_y"));
        CartographyValidator.requireValidProjection(projection);
        return projection;
    }

    private static boolean finite(String value) {
        try { return Double.isFinite(Double.parseDouble(value)); }
        catch (NumberFormatException failure) { return false; }
    }
}
