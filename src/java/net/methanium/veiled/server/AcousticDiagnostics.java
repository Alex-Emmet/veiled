package net.methanium.veiled.server;

import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;
import net.methanium.veiled.acoustic.AcousticTopologyBuilder;
import net.methanium.veiled.acoustic.AcousticMapValidator;
import net.methanium.veiled.acoustic.AcousticConstants;
import net.minecraft.server.level.ServerPlayer;

final class AcousticDiagnostics {
    private AcousticDiagnostics() {}

    static List<String> inspectEditor(GameManager manager, ServerPlayer player) {
        if (!manager.canModifyEditorWorld(player)) throw new VeiledOperationException("Enter your active editor world first.");
        var map = manager.mapAdmin.draft(player.getUUID()).build();
        var topology = new AcousticTopologyBuilder().build(player.level(), map);
        var pos = player.blockPosition();
        var room = topology.nightRooms().roomAt(pos);
        var nearest = topology.portals().stream().min(Comparator.comparingDouble(portal -> portal.position().distSqr(pos)));
        List<String> lines = new ArrayList<>(List.of("Night room: " + (room == null ? "none" : room.value()),
            "Cell: " + topology.typeAt(pos), "Nearest portal: " + nearest.map(portal ->
                portal.kind() + " at " + portal.position().toShortString()).orElse("none")));
        new AcousticMapValidator().validate(map, topology).issues().forEach(issue -> lines.addAll(issue.arguments()));
        return lines;
    }

    static List<String> distance(GameManager manager, ServerPlayer speaker, ServerPlayer listener) {
        var active = manager.startup.activeMatch;
        if (active == null) throw new VeiledOperationException("No active acoustic runtime.");
        var runtime = active.runtime().acoustics();
        int cost = runtime.cost(speaker.getUUID(), listener.getUUID());
        return List.of(speaker.getName().getString() + " -> " + listener.getName().getString(),
            "cost: " + (cost == AcousticConstants.IMPASSABLE ? "blocked" : cost + " / " + AcousticConstants.MAX_HEARING_COST),
            "audible: " + (runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()) ? "yes" : "no"),
            "portal revision: " + runtime.portalRevision());
    }
}
