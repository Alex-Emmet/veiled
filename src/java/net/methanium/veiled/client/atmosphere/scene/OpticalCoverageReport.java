package net.methanium.veiled.client.atmosphere.scene;

import com.google.common.hash.Hashing;
import com.mojang.logging.LogUtils;
import java.nio.charset.StandardCharsets;
import java.util.BitSet;
import java.util.Collection;
import net.methanium.veiled.client.atmosphere.scene.model.OpticalModelAtlas;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.reflection.ReflectionControlAtlas;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainTile.Tile;
import net.minecraft.client.Minecraft;

final class OpticalCoverageReport {
    private OpticalCoverageReport() {}

    static String describe(Collection<Tile> tiles, OpticalModelAtlas atlas, int extent, String status, int proofRevision) {
        var fingerprint = Hashing.sha256().newHasher();
        Minecraft.getInstance().getResourceManager().listPacks().forEach(pack ->
            fingerprint.putString(pack.packId(), StandardCharsets.UTF_8).putByte((byte) 0));
        var resident = new BitSet();
        int candidates = 0, cubes = 0, meshes = 0;
        for (var data : tiles) {
            var tile = data.resident();
            candidates += tile.modelCandidates();
            cubes += tile.cubeCells();
            meshes += tile.meshCells();
            for (int model : tile.models()) resident.set(model);
        }
        atlas.addCoverageEvidence(resident, fingerprint);
        int controls = ReflectionControlAtlas.addCoverageEvidence(fingerprint);
        int fullWeightInset = RendererContract.LPV_DIRECT_SUPPORT_HALO
            + Math.max(RendererContract.LPV_DIRECT_FADE_END, extent / RendererContract.LPV_DIRECT_FADE_DIVISOR);
        int fullWeightWidth = Math.max(0, extent - 2 * fullWeightInset);
        int solveWidth = Math.max(0, extent - 2 * RendererContract.LPV_SECONDARY_SOLVE_HALO);
        int sampleWidth = Math.max(0, extent - 2 * RendererContract.LPV_SECONDARY_SAMPLE_HALO);
        String report = "Veiled client optical coverage, " + status + " asset evidence=" + fingerprint.hash()
            + " exterior proof revision=" + proofRevision
            + " light volume width=" + extent + " maximum full traced light width=" + fullWeightWidth
            + " direct support halo=" + RendererContract.LPV_DIRECT_SUPPORT_HALO
            + " direct DDA events=" + RendererContract.LPV_DIRECT_DDA_EVENTS
            + " direct candidates=" + RendererContract.LPV_DIRECT_CANDIDATE_LIMIT
            + " direct geometry work=" + RendererContract.LPV_DIRECT_GEOMETRY_WORK_LIMIT
            + " maximum secondary solve width=" + solveWidth + " maximum secondary sample core width=" + sampleWidth
            + " baked cubes=" + cubes + " baked meshes=" + meshes + " unverified model cells=" + (candidates - cubes - meshes)
            + " validated reflection sprites=" + controls;
        LogUtils.getLogger().info(report);
        return report;
    }
}
